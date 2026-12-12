#!/usr/bin/env python3
"""Build one standalone yearly SQLite archive for the Android multi-year app.

The CSV input format is the same as the project's source_data snapshots. Every
archive has the common schema consumed by Android. Pass a different --year and
new CSV files to build an independent database for any year.
"""
from __future__ import annotations

import argparse
import csv
import os
import sqlite3
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_DETAIL = ROOT / 'source_data/activity_rows_intermediate.csv'
DEFAULT_TOTAL = ROOT / 'source_data/printed_totals_intermediate.csv'
DEFAULT_DB = ROOT / 'android-app/app/src/main/assets/data/years/taxpayer_2025.db'
DEFAULT_2025_TOTAL = 255816316673
DEFAULT_2025_PDF = 'البياناتالداخليهلعام2025كاملة----.pdf'
DEFAULT_2025_PAGES = 4981

SCHEMA = '''
PRAGMA foreign_keys=ON;
CREATE TABLE metadata (key TEXT PRIMARY KEY, value TEXT NOT NULL);
CREATE TABLE cards (
  source_page INTEGER NOT NULL,
  source_slot TEXT NOT NULL,
  source_number TEXT NOT NULL,
  taxpayer_name TEXT NOT NULL,
  tax_id TEXT,
  info_code TEXT,
  declaration_office TEXT,
  fiscal_year TEXT NOT NULL DEFAULT '',
  full_value INTEGER NOT NULL DEFAULT 0,
  full_value_usd REAL,
  regulatory_value INTEGER NOT NULL DEFAULT 0,
  customs_duties INTEGER NOT NULL DEFAULT 0,
  other_revenues INTEGER NOT NULL DEFAULT 0,
  profit_tax INTEGER NOT NULL DEFAULT 0,
  sales_tax INTEGER NOT NULL DEFAULT 0,
  vat INTEGER NOT NULL DEFAULT 0,
  detail_rows INTEGER NOT NULL DEFAULT 0,
  detail_transactions INTEGER NOT NULL DEFAULT 0,
  detail_value INTEGER NOT NULL DEFAULT 0,
  detail_currency REAL,
  printed_rows INTEGER NOT NULL DEFAULT 0,
  printed_transactions INTEGER,
  printed_value INTEGER,
  printed_currency REAL,
  PRIMARY KEY (source_page, source_slot, source_number, taxpayer_name)
);
CREATE TABLE activity_details (
  detail_id INTEGER PRIMARY KEY AUTOINCREMENT,
  source_page INTEGER NOT NULL,
  source_slot TEXT NOT NULL,
  source_number TEXT NOT NULL,
  taxpayer_name TEXT NOT NULL,
  tax_id TEXT,
  info_code TEXT,
  activity TEXT NOT NULL,
  office TEXT,
  fiscal_year TEXT NOT NULL,
  transaction_count INTEGER,
  value INTEGER,
  value_in_currency REAL,
  FOREIGN KEY (source_page, source_slot, source_number, taxpayer_name)
    REFERENCES cards(source_page, source_slot, source_number, taxpayer_name)
);
CREATE TABLE printed_totals (
  total_id INTEGER PRIMARY KEY AUTOINCREMENT,
  source_page INTEGER NOT NULL,
  source_slot TEXT NOT NULL,
  source_number TEXT NOT NULL,
  taxpayer_name TEXT NOT NULL,
  tax_id TEXT,
  info_code TEXT,
  summary_label TEXT NOT NULL,
  fiscal_year TEXT NOT NULL,
  transaction_count INTEGER,
  value INTEGER,
  value_in_currency REAL,
  FOREIGN KEY (source_page, source_slot, source_number, taxpayer_name)
    REFERENCES cards(source_page, source_slot, source_number, taxpayer_name)
);
CREATE INDEX idx_cards_name ON cards(taxpayer_name COLLATE NOCASE);
CREATE INDEX idx_cards_number ON cards(source_number);
CREATE INDEX idx_cards_taxid ON cards(tax_id);
CREATE INDEX idx_cards_page ON cards(source_page);
CREATE INDEX idx_details_card ON activity_details(source_page, source_slot, source_number, taxpayer_name);
CREATE INDEX idx_totals_card ON printed_totals(source_page, source_slot, source_number, taxpayer_name);
'''


def number(value: str | None, field: str, row_number: int, nullable: bool = True) -> int | None:
    text = (value or '').strip().replace(',', '').replace('\u066c', '')
    if not text:
        if nullable:
            return None
        raise ValueError(f'Row {row_number}: required numeric field {field} is blank')
    if not text.isdigit():
        raise ValueError(f'Row {row_number}: invalid numeric {field}: {value!r}')
    return int(text)


def read_rows(path: Path, is_total: bool, default_year: int):
    with path.open(encoding='utf-8-sig', newline='') as stream:
        reader = csv.DictReader(stream)
        required = {'Page', 'SourceNumber', 'SourceSlot', 'TaxpayerName', 'Activity'}
        missing = required.difference(reader.fieldnames or [])
        if missing:
            raise ValueError(f'{path}: missing CSV columns: {", ".join(sorted(missing))}')
        for index, row in enumerate(reader, 2):
            source_page = number(row.get('Page'), 'Page', index, nullable=False)
            source_number = (row.get('SourceNumber') or '').strip()
            slot = (row.get('SourceSlot') or '').strip()
            name = (row.get('TaxpayerName') or '').strip()
            if not source_number or not slot or not name:
                raise ValueError(f'Row {index}: missing printed card key')
            year = (row.get('FiscalYear') or '').strip() or str(default_year)
            values = {
                'page': source_page,
                'slot': slot,
                'number': source_number,
                'name': name,
                'tax_id': (row.get('TaxID') or '').strip() or None,
                'info': (row.get('InfoCode') or '').strip() or None,
                'year': year,
                'count': number(row.get('TransactionCount'), 'TransactionCount', index),
                'value': number(row.get('Value'), 'Value', index),
                'currency': number(row.get('ValueInCurrency'), 'ValueInCurrency', index),
            }
            if is_total:
                values['summary'] = (row.get('Activity') or '').strip() or 'اجمالي'
            else:
                values['activity'] = (row.get('Activity') or '').strip()
                values['office'] = (row.get('Office') or '').strip() or None
                if not values['activity']:
                    raise ValueError(f'Row {index}: activity is blank')
            yield values


def main():
    parser = argparse.ArgumentParser(description='Build one Android-compatible SQLite database for a single year.')
    parser.add_argument('--year', type=int, default=2025, help='Four-digit year stored in metadata.source_year')
    parser.add_argument('--details', type=Path, default=DEFAULT_DETAIL, help='Activity rows CSV')
    parser.add_argument('--totals', type=Path, default=DEFAULT_TOTAL, help='Printed totals CSV')
    parser.add_argument('--db', type=Path, default=DEFAULT_DB, help='Output SQLite file')
    parser.add_argument('--source-pdf', default=None, help='Optional original PDF filename')
    parser.add_argument('--page-count', type=int, default=None, help='Optional source PDF page count')
    parser.add_argument('--general-total', type=int, default=None, help='Optional printed general total')
    args = parser.parse_args()

    if args.year < 1000 or args.year > 9999:
        parser.error('--year must be between 1000 and 9999')
    if args.page_count is not None and args.page_count < 0:
        parser.error('--page-count cannot be negative')

    is_default_2025 = args.year == 2025 and args.details.resolve() == DEFAULT_DETAIL.resolve() and args.totals.resolve() == DEFAULT_TOTAL.resolve()
    source_pdf = args.source_pdf if args.source_pdf is not None else (DEFAULT_2025_PDF if is_default_2025 else '')
    page_count = args.page_count if args.page_count is not None else (DEFAULT_2025_PAGES if is_default_2025 else 0)
    general_total = args.general_total if args.general_total is not None else (DEFAULT_2025_TOTAL if is_default_2025 else 0)

    args.db.parent.mkdir(parents=True, exist_ok=True)
    temp_db = args.db.with_name(args.db.name + '.tmp')
    if temp_db.exists():
        temp_db.unlink()

    details = list(read_rows(args.details, False, args.year))
    totals = list(read_rows(args.totals, True, args.year))
    if not details and not totals:
        raise ValueError('Both CSV inputs are empty; refusing to create an unusable year database.')

    con = sqlite3.connect(temp_db)
    try:
        con.executescript(SCHEMA)
        con.execute('PRAGMA journal_mode=DELETE')
        con.execute('PRAGMA synchronous=FULL')
        metadata = [
            ('source_pdf', source_pdf),
            ('source_year', str(args.year)),
            ('pdf_page_count', str(page_count)),
            ('pdf_general_total_value', str(general_total)),
            ('general_total_value', str(general_total)),
            ('detail_rows', str(len(details))),
            ('printed_total_rows', str(len(totals))),
            ('database_version', '2'),
            ('data_profile', 'activities'),
        ]
        con.executemany('INSERT INTO metadata(key,value) VALUES (?,?)', metadata)

        card_meta = {}
        for row in details + totals:
            key = (row['page'], row['slot'], row['number'], row['name'])
            item = card_meta.setdefault(key, {'tax_id': None, 'info': None, 'office': None, 'year': str(args.year)})
            if item['tax_id'] is None and row['tax_id'] is not None:
                item['tax_id'] = row['tax_id']
            if item['info'] is None and row['info'] is not None:
                item['info'] = row['info']
            if item['office'] is None and row.get('office') is not None:
                item['office'] = row['office']
            if item['year'] == str(args.year) and row.get('year'):
                item['year'] = row['year']

        con.executemany('''INSERT INTO cards(
            source_page,source_slot,source_number,taxpayer_name,tax_id,info_code,declaration_office,fiscal_year
        ) VALUES (?,?,?,?,?,?,?,?)''', [
            (*key, value['tax_id'], value['info'], value['office'], value['year'])
            for key, value in card_meta.items()
        ])
        con.executemany('''INSERT INTO activity_details(source_page,source_slot,source_number,taxpayer_name,tax_id,info_code,
                           activity,office,fiscal_year,transaction_count,value,value_in_currency)
                           VALUES (?,?,?,?,?,?,?,?,?,?,?,?)''', [
            (r['page'], r['slot'], r['number'], r['name'], r['tax_id'], r['info'], r['activity'], r['office'], r['year'], r['count'], r['value'], r['currency'])
            for r in details
        ])
        con.executemany('''INSERT INTO printed_totals(source_page,source_slot,source_number,taxpayer_name,tax_id,info_code,
                           summary_label,fiscal_year,transaction_count,value,value_in_currency)
                           VALUES (?,?,?,?,?,?,?,?,?,?,?)''', [
            (r['page'], r['slot'], r['number'], r['name'], r['tax_id'], r['info'], r['summary'], r['year'], r['count'], r['value'], r['currency'])
            for r in totals
        ])
        con.execute('''UPDATE cards SET
            detail_rows=(SELECT COUNT(*) FROM activity_details d WHERE d.source_page=cards.source_page AND d.source_slot=cards.source_slot AND d.source_number=cards.source_number AND d.taxpayer_name=cards.taxpayer_name),
            detail_transactions=COALESCE((SELECT SUM(d.transaction_count) FROM activity_details d WHERE d.source_page=cards.source_page AND d.source_slot=cards.source_slot AND d.source_number=cards.source_number AND d.taxpayer_name=cards.taxpayer_name),0),
            detail_value=COALESCE((SELECT SUM(d.value) FROM activity_details d WHERE d.source_page=cards.source_page AND d.source_slot=cards.source_slot AND d.source_number=cards.source_number AND d.taxpayer_name=cards.taxpayer_name),0),
            detail_currency=COALESCE((SELECT SUM(d.value_in_currency) FROM activity_details d WHERE d.source_page=cards.source_page AND d.source_slot=cards.source_slot AND d.source_number=cards.source_number AND d.taxpayer_name=cards.taxpayer_name),0),
            printed_rows=(SELECT COUNT(*) FROM printed_totals t WHERE t.source_page=cards.source_page AND t.source_slot=cards.source_slot AND t.source_number=cards.source_number AND t.taxpayer_name=cards.taxpayer_name),
            printed_transactions=(SELECT SUM(t.transaction_count) FROM printed_totals t WHERE t.source_page=cards.source_page AND t.source_slot=cards.source_slot AND t.source_number=cards.source_number AND t.taxpayer_name=cards.taxpayer_name),
            printed_value=(SELECT SUM(t.value) FROM printed_totals t WHERE t.source_page=cards.source_page AND t.source_slot=cards.source_slot AND t.source_number=cards.source_number AND t.taxpayer_name=cards.taxpayer_name),
            printed_currency=(SELECT SUM(t.value_in_currency) FROM printed_totals t WHERE t.source_page=cards.source_page AND t.source_slot=cards.source_slot AND t.source_number=cards.source_number AND t.taxpayer_name=cards.taxpayer_name)
        ''')
        con.commit()
        con.execute('ANALYZE')
        con.execute('PRAGMA optimize')
        con.commit()

        check = {
            'details': con.execute('SELECT COUNT(*) FROM activity_details').fetchone()[0],
            'totals': con.execute('SELECT COUNT(*) FROM printed_totals').fetchone()[0],
            'cards': con.execute('SELECT COUNT(*) FROM cards').fetchone()[0],
            'detail_value': con.execute('SELECT COALESCE(SUM(value),0) FROM activity_details').fetchone()[0],
            'year': con.execute("SELECT value FROM metadata WHERE key='source_year'").fetchone()[0],
            'integrity': con.execute('PRAGMA integrity_check').fetchone()[0],
        }
        if check['integrity'] != 'ok':
            raise AssertionError(f'SQLite integrity check failed: {check!r}')
        if check['year'] != str(args.year):
            raise AssertionError(f'Year metadata mismatch: {check!r}')

        if is_default_2025:
            expected = {
                'details': 39188,
                'totals': 479,
                'cards': 38698,
                'detail_value': 255816316932,
                'year': '2025',
                'integrity': 'ok',
            }
            if check != expected:
                raise AssertionError(f'2025 source verification failed: {check!r} != {expected!r}')
            variance = con.execute('SELECT COUNT(*) FROM cards WHERE printed_rows>0 AND printed_value!=detail_value').fetchone()[0]
            if variance != 22:
                raise AssertionError(f'Expected 22 printed/detail variance cards, found {variance}')

        con.close()
        os.replace(temp_db, args.db)
        print('Year database built and checked:', check)
        print(f'Database path: {args.db}')
        print(f'Database size: {args.db.stat().st_size:,} bytes')
    finally:
        con.close()
        if temp_db.exists():
            temp_db.unlink()


if __name__ == '__main__':
    main()

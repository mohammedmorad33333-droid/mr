#!/usr/bin/env python3
"""Build a standalone customs-year SQLite archive from the annual Excel workbook.

Expected workbook sheets: 'ملخص ومطابقة' and 'البيانات الجمركية'. The workbook
format follows the 2026 source used by this project. The year is read from B8
in the summary sheet; the output is a separate database file for that year.
"""
from __future__ import annotations

import argparse
import os
import sqlite3
from decimal import Decimal, InvalidOperation, ROUND_HALF_UP
from pathlib import Path

from openpyxl import load_workbook

ROOT = Path(__file__).resolve().parents[1]

SCHEMA = """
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
  fiscal_year TEXT NOT NULL,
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
"""


def clean_text(value):
    if value is None:
        return None
    return str(value).strip() or None


def source_integer(value, field: str) -> int:
    if value is None or value == "":
        return 0
    try:
        decimal_value = Decimal(str(value))
    except (InvalidOperation, ValueError) as error:
        raise ValueError(f"Invalid number in {field}: {value!r}") from error
    if decimal_value != decimal_value.to_integral_value():
        raise ValueError(f"Expected an integer in {field}: {value!r}")
    return int(decimal_value)


def main():
    parser = argparse.ArgumentParser(description="Create one customs SQLite database from an annual Excel workbook.")
    parser.add_argument("--xlsx", type=Path, required=True, help="Annual customs workbook")
    parser.add_argument("--db", type=Path, default=None, help="Output database path (optional)")
    args = parser.parse_args()

    if not args.xlsx.is_file():
        parser.error(f"Excel workbook not found: {args.xlsx}")

    workbook = load_workbook(args.xlsx, read_only=True, data_only=True)
    try:
        if "ملخص ومطابقة" not in workbook.sheetnames or "البيانات الجمركية" not in workbook.sheetnames:
            raise ValueError("Workbook must contain 'ملخص ومطابقة' and 'البيانات الجمركية' sheets")
        summary = workbook["ملخص ومطابقة"]
        try:
            year = str(int(summary["B8"].value))
            rate = Decimal(str(summary["B10"].value))
        except (TypeError, ValueError, InvalidOperation) as error:
            raise ValueError("Year (B8) and USD rate (B10) must be valid numbers") from error
        if len(year) != 4 or int(year) < 1000 or int(year) > 9999:
            raise ValueError(f"The workbook contains an invalid year: {year}")
        if rate <= 0:
            raise ValueError("The exchange rate in B10 must be greater than zero")
        source_pdf = clean_text(summary["B11"].value) or ""
        page_count = source_integer(summary["B25"].value, "PDF page count")
        worksheet = workbook["البيانات الجمركية"]

        if args.db is not None:
            output_path = args.db
        elif year == "2026":
            output_path = ROOT / "android-app/app/src/main/assets/data/taxpayer_data.db"
        else:
            output_path = ROOT / f"android-app/app/src/main/assets/data/years/taxpayer_{year}.db"
        output_path.parent.mkdir(parents=True, exist_ok=True)
        temporary = output_path.with_name(output_path.name + ".tmp")
        temporary.unlink(missing_ok=True)

        connection = sqlite3.connect(temporary)
        total_records = 0
        sums = [0] * 7
        try:
            connection.executescript(SCHEMA)
            connection.execute("PRAGMA journal_mode=DELETE")
            connection.execute("PRAGMA synchronous=FULL")
            card_sql = """INSERT INTO cards (
              source_page,source_slot,source_number,taxpayer_name,tax_id,info_code,
              declaration_office,fiscal_year,full_value,full_value_usd,regulatory_value,
              customs_duties,other_revenues,profit_tax,sales_tax,vat,
              detail_rows,detail_transactions,detail_value,detail_currency)
              VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)"""
            detail_sql = """INSERT INTO activity_details (
              source_page,source_slot,source_number,taxpayer_name,tax_id,info_code,
              activity,office,fiscal_year,transaction_count,value,value_in_currency)
              VALUES (?,?,?,?,?,?,?,?,?,?,?,?)"""

            for row_number, row in enumerate(worksheet.iter_rows(min_row=2, values_only=True), 2):
                values = list(row[:15])
                if not any(value is not None and value != "" for value in values):
                    continue
                values += [None] * (15 - len(values))
                number, tax_id, name, office, fiscal_year, full, _usd, regulatory, duties, other, profit, sales, vat, page, position = values
                name = clean_text(name) or ""
                source_number = clean_text(number) or ""
                if not name or not source_number:
                    raise ValueError(f"Row {row_number}: taxpayer name and source number are required")
                source_page = source_integer(page, f"page at row {row_number}")
                if source_page <= 0:
                    raise ValueError(f"Row {row_number}: source page must be greater than zero")
                source_slot = f"سجل-{source_integer(position, f'position at row {row_number}')}"
                full_value = source_integer(full, f"full value at row {row_number}")
                usd_value = float((Decimal(full_value) / rate).quantize(Decimal("0.01"), rounding=ROUND_HALF_UP))
                other_values = [
                    source_integer(regulatory, f"regulatory value at row {row_number}"),
                    source_integer(duties, f"customs duties at row {row_number}"),
                    source_integer(other, f"other revenues at row {row_number}"),
                    source_integer(profit, f"profit tax at row {row_number}"),
                    source_integer(sales, f"sales tax at row {row_number}"),
                    source_integer(vat, f"VAT at row {row_number}"),
                ]
                office_text = clean_text(office)
                year_text = clean_text(fiscal_year) or year
                card_key = (source_page, source_slot, source_number, name)
                connection.execute(card_sql, (
                    *card_key, clean_text(tax_id), None, office_text, year_text,
                    full_value, usd_value, *other_values, 1, 1, full_value, usd_value,
                ))
                connection.execute(detail_sql, (
                    *card_key, clean_text(tax_id), None, "البيانات الجمركية", office_text,
                    year_text, 1, full_value, usd_value,
                ))
                total_records += 1
                sums[0] += full_value
                for index, amount in enumerate(other_values, 1):
                    sums[index] += amount

            metadata = {
                "source_pdf": source_pdf,
                "source_year": year,
                "pdf_page_count": str(page_count),
                "usd_rate": str(rate),
                "record_count": str(total_records),
                "general_total_value": str(sums[0]),
                "total_regulatory_value": str(sums[1]),
                "total_customs_duties": str(sums[2]),
                "total_other_revenues": str(sums[3]),
                "total_profit_tax": str(sums[4]),
                "total_sales_tax": str(sums[5]),
                "total_vat": str(sums[6]),
                "database_version": "2",
                "data_profile": "customs",
            }
            connection.executemany("INSERT INTO metadata(key,value) VALUES(?,?)", metadata.items())
            connection.execute("ANALYZE")
            connection.commit()

            integrity = connection.execute("PRAGMA integrity_check").fetchone()[0]
            foreign_key_errors = connection.execute("PRAGMA foreign_key_check").fetchall()
            card_count = connection.execute("SELECT COUNT(*) FROM cards").fetchone()[0]
            detail_count = connection.execute("SELECT COUNT(*) FROM activity_details").fetchone()[0]
            if integrity != "ok" or foreign_key_errors or card_count != total_records or detail_count != total_records:
                raise AssertionError("Generated database failed integrity, foreign-key, or count validation")
            connection.close()
            os.replace(temporary, output_path)
            print(f"Built {output_path}")
            print(f"Year={year}; cards={card_count}; activity_rows={detail_count}; full_value={sums[0]}; USD_rate={rate}")
        finally:
            connection.close()
            temporary.unlink(missing_ok=True)
    finally:
        workbook.close()


if __name__ == "__main__":
    main()

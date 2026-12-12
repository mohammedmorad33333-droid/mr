#!/usr/bin/env python3
"""Independent row-level integrity checks for the offline Android SQLite snapshot."""
import csv
import sqlite3
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DB = ROOT / 'android-app/app/src/main/assets/data/years/taxpayer_2025.db'
DETAILS = ROOT / 'source_data/activity_rows_intermediate.csv'
TOTALS = ROOT / 'source_data/printed_totals_intermediate.csv'

def n(value):
    value = (value or '').strip().replace(',', '').replace('\u066c', '')
    return None if not value else int(value)

def rows(path, total=False):
    with path.open(encoding='utf-8-sig', newline='') as f:
        for row in csv.DictReader(f):
            base = (
                int(row['Page']), (row['SourceSlot'] or '').strip(), (row['SourceNumber'] or '').strip(),
                (row['TaxpayerName'] or '').strip(), (row.get('TaxID') or '').strip() or None,
                (row.get('InfoCode') or '').strip() or None,
            )
            if total:
                yield base + ((row.get('Activity') or '').strip() or 'اجمالي', (row.get('FiscalYear') or '').strip() or '2025',
                              n(row.get('TransactionCount')), n(row.get('Value')), n(row.get('ValueInCurrency')))
            else:
                yield base + ((row.get('Activity') or '').strip(), (row.get('Office') or '').strip() or None,
                              (row.get('FiscalYear') or '').strip() or '2025', n(row.get('TransactionCount')),
                              n(row.get('Value')), n(row.get('ValueInCurrency')))

def main():
    con = sqlite3.connect(f'file:{DB}?mode=ro', uri=True)
    con.execute('PRAGMA foreign_keys=ON')
    assert con.execute('PRAGMA integrity_check').fetchone()[0] == 'ok'
    assert not con.execute('PRAGMA foreign_key_check').fetchall()
    src_details = list(rows(DETAILS, False))
    db_details = list(con.execute('''SELECT source_page,source_slot,source_number,taxpayer_name,tax_id,info_code,
                                    activity,office,fiscal_year,transaction_count,value,value_in_currency
                                    FROM activity_details ORDER BY detail_id'''))
    src_totals = list(rows(TOTALS, True))
    db_totals = list(con.execute('''SELECT source_page,source_slot,source_number,taxpayer_name,tax_id,info_code,
                                   summary_label,fiscal_year,transaction_count,value,value_in_currency
                                   FROM printed_totals ORDER BY total_id'''))
    assert src_details == db_details, 'Activity rows differ from source CSV'
    assert src_totals == db_totals, 'Printed total rows differ from source CSV'
    assert con.execute('SELECT COUNT(*) FROM cards').fetchone()[0] == 38698
    assert con.execute('SELECT COUNT(*) FROM activity_details').fetchone()[0] == 39188
    assert con.execute('SELECT COUNT(*) FROM printed_totals').fetchone()[0] == 479
    assert con.execute('SELECT SUM(value) FROM activity_details').fetchone()[0] == 255816316932
    assert con.execute('SELECT COUNT(*) FROM cards WHERE printed_rows>0 AND printed_value!=detail_value').fetchone()[0] == 22
    assert con.execute('SELECT COUNT(*) FROM cards WHERE detail_rows=0 AND printed_rows>0').fetchone()[0] == 0
    assert con.execute('SELECT COUNT(*) FROM (SELECT source_page,source_slot,source_number,taxpayer_name FROM cards GROUP BY 1,2,3,4 HAVING COUNT(*)>1)').fetchone()[0] == 0
    assert con.execute("SELECT COUNT(*) FROM cards WHERE source_number='****'").fetchone()[0] > 0
    print('PASS: SQLite integrity, foreign keys, all source rows, card keys, counts, and totals verified.')
    print('Checked rows: activities=%s; printed totals=%s; cards=%s' % (len(db_details), len(db_totals), con.execute('SELECT COUNT(*) FROM cards').fetchone()[0]))
    print('General total difference (detail sum minus printed PDF total): %s' % (255816316932 - 255816316673))
    con.close()

if __name__ == '__main__':
    main()

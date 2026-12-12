package com.manus.taxpayer;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LocalDatabase {
    private static final int DEFAULT_YEAR = 2026;
    private static final String PREFS = "year_selection";
    private static final String PREF_CURRENT_YEAR = "current_year";
    private static final Pattern DATABASE_NAME = Pattern.compile("taxpayer_(\\d{4})\\.db");

    private final Context context;
    private final File databasesDirectory;
    private final Map<Integer, SQLiteDatabase> openDatabases = new HashMap<>();
    private int currentYear = DEFAULT_YEAR;

    LocalDatabase(Context context) throws IOException {
        this.context = context.getApplicationContext();
        this.databasesDirectory = this.context.getDatabasePath("placeholder.db").getParentFile();
        if (databasesDirectory == null) throw new IOException("Cannot resolve the private database folder");
        if (!databasesDirectory.exists() && !databasesDirectory.mkdirs()) {
            throw new IOException("Cannot create the private database folder");
        }

        installBundledDatabaseIfMissing("data/taxpayer_data.db", DEFAULT_YEAR);
        installBundledYearDatabases();

        List<Integer> available = availableYears();
        if (available.isEmpty()) throw new IOException("No valid yearly databases were found");

        SharedPreferences preferences = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int savedYear = preferences.getInt(PREF_CURRENT_YEAR, DEFAULT_YEAR);
        currentYear = available.contains(savedYear) ? savedYear : available.get(0);
        preferences.edit().putInt(PREF_CURRENT_YEAR, currentYear).apply();
    }

    private File databaseFile(int year) {
        return new File(databasesDirectory, "taxpayer_" + year + ".db");
    }

    private void installBundledDatabaseIfMissing(String assetPath, int expectedYear) throws IOException {
        File target = databaseFile(expectedYear);
        if (target.exists() && target.length() > 0) {
            int foundYear = inspectDatabaseYear(target);
            if (foundYear == expectedYear) return;
            throw new IOException("The installed database for " + expectedYear + " is invalid");
        }

        File temporary = new File(target.getAbsolutePath() + ".tmp");
        try (InputStream input = context.getAssets().open(assetPath);
             FileOutputStream output = new FileOutputStream(temporary)) {
            copy(input, output);
            output.getFD().sync();
        } catch (IOException error) {
            temporary.delete();
            throw error;
        }

        int foundYear = inspectDatabaseYear(temporary);
        if (foundYear != expectedYear) {
            temporary.delete();
            throw new IOException("Bundled database year does not match " + expectedYear);
        }
        if (!temporary.renameTo(target)) {
            temporary.delete();
            throw new IOException("Could not install the local database for " + expectedYear);
        }
    }


    private void installBundledYearDatabases() throws IOException {
        String[] bundledFiles = context.getAssets().list("data/years");
        if (bundledFiles == null) return;
        for (String assetName : bundledFiles) {
            Matcher matcher = DATABASE_NAME.matcher(assetName);
            if (!matcher.matches()) continue;
            int year;
            try {
                year = Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ignored) {
                continue;
            }
            installBundledDatabaseIfMissing("data/years/" + assetName, year);
        }
    }

    synchronized int inspectDatabaseYear(File file) throws IOException {
        SQLiteDatabase probe = null;
        try {
            if (file == null || !file.isFile() || file.length() < 100) {
                throw new IOException("The selected file is not a valid SQLite database");
            }
            probe = SQLiteDatabase.openDatabase(file.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            String yearText = metadataText(probe, "source_year");
            int year;
            try {
                year = Integer.parseInt(yearText);
            } catch (NumberFormatException error) {
                throw new IOException("The database does not contain a valid source_year", error);
            }
            if (year < 1000 || year > 9999) throw new IOException("The database year must be between 1000 and 9999");

            // Validate the common schema consumed by every year in the Android app.
            probe.rawQuery("SELECT source_page,source_slot,source_number,taxpayer_name,tax_id,info_code,\"declaration_office\",fiscal_year,full_value,full_value_usd,regulatory_value,customs_duties,other_revenues,profit_tax,sales_tax,vat,detail_rows,detail_transactions,detail_value,detail_currency,printed_rows,printed_transactions,printed_value,printed_currency FROM cards LIMIT 0", null).close();
            probe.rawQuery("SELECT detail_id,source_page,source_slot,source_number,taxpayer_name,tax_id,info_code,activity,office,fiscal_year,transaction_count,value,value_in_currency FROM activity_details LIMIT 0", null).close();
            probe.rawQuery("SELECT total_id,source_page,source_slot,source_number,taxpayer_name,tax_id,info_code,summary_label,fiscal_year,transaction_count,value,value_in_currency FROM printed_totals LIMIT 0", null).close();
            probe.rawQuery("SELECT key,value FROM metadata LIMIT 0", null).close();
            return year;
        } catch (IOException error) {
            throw error;
        } catch (Exception error) {
            throw new IOException("The selected database structure is not compatible with this app", error);
        } finally {
            if (probe != null && probe.isOpen()) probe.close();
        }
    }

    synchronized int installDatabase(File source, boolean replaceExisting) throws IOException {
        int year = inspectDatabaseYear(source);
        File target = databaseFile(year);
        if (target.exists() && !replaceExisting) {
            throw new IOException("YEAR_ALREADY_EXISTS:" + year);
        }

        closeDatabase(year);
        File temporary = new File(databasesDirectory, "taxpayer_" + year + ".importing");
        File backup = new File(databasesDirectory, "taxpayer_" + year + ".previous");
        temporary.delete();
        backup.delete();

        try (FileInputStream input = new FileInputStream(source);
             FileOutputStream output = new FileOutputStream(temporary)) {
            copy(input, output);
            output.getFD().sync();
        } catch (IOException error) {
            temporary.delete();
            throw error;
        }

        if (inspectDatabaseYear(temporary) != year) {
            temporary.delete();
            throw new IOException("The imported database year changed during copying");
        }

        boolean movedOld = false;
        if (target.exists()) {
            movedOld = target.renameTo(backup);
            if (!movedOld) {
                temporary.delete();
                throw new IOException("Could not preserve the current database before replacement");
            }
        }
        if (!temporary.renameTo(target)) {
            temporary.delete();
            if (movedOld) backup.renameTo(target);
            throw new IOException("Could not install the imported database");
        }
        backup.delete();

        currentYear = year;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putInt(PREF_CURRENT_YEAR, currentYear).apply();
        return year;
    }

    synchronized boolean hasYear(int year) {
        return databaseFile(year).isFile();
    }

    synchronized void setCurrentYear(int year) throws IOException {
        if (year < 1000 || year > 9999 || !hasYear(year)) {
            throw new IOException("The selected year is not available");
        }
        // Opening the database here ensures that the selected archive is valid.
        rawDatabase(year);
        currentYear = year;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putInt(PREF_CURRENT_YEAR, currentYear).apply();
    }

    synchronized int currentYear() {
        return currentYear;
    }

    synchronized String yearsJson() {
        JSONArray years = new JSONArray();
        for (Integer year : availableYears()) years.put(year);
        return years.toString();
    }

    private List<Integer> availableYears() {
        List<Integer> years = new ArrayList<>();
        File[] files = databasesDirectory.listFiles();
        if (files == null) return years;
        for (File file : files) {
            Matcher matcher = DATABASE_NAME.matcher(file.getName());
            if (!matcher.matches() || !file.isFile() || file.length() == 0) continue;
            try {
                int year = Integer.parseInt(matcher.group(1));
                if (inspectDatabaseYear(file) == year) years.add(year);
            } catch (Exception ignored) {
                // Invalid archives are omitted from the year selector, not deleted.
            }
        }
        Collections.sort(years, Collections.reverseOrder());
        return years;
    }

    synchronized SQLiteDatabase rawDatabase() {
        return rawDatabase(currentYear);
    }

    synchronized SQLiteDatabase rawDatabase(int year) {
        SQLiteDatabase db = openDatabases.get(year);
        if (db != null && db.isOpen()) return db;
        File file = databaseFile(year);
        if (!file.isFile()) throw new IllegalStateException("No database is installed for " + year);
        db = SQLiteDatabase.openDatabase(file.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
        openDatabases.put(year, db);
        return db;
    }

    synchronized File databaseFileForYear(int year) {
        if (!hasYear(year)) throw new IllegalStateException("No database is installed for " + year);
        return databaseFile(year);
    }

    synchronized File selectedDatabaseFile() {
        return databaseFileForYear(currentYear);
    }

    synchronized String statsJson(int year) {
        JSONObject result = new JSONObject();
        SQLiteDatabase db = rawDatabase(year);
        try {
            result.put("cards", scalar(db, "SELECT COUNT(*) FROM cards"));
            result.put("details", scalar(db, "SELECT COUNT(*) FROM activity_details"));
            result.put("printedTotals", scalar(db, "SELECT COUNT(*) FROM printed_totals"));
            result.put("detailValue", scalar(db, "SELECT COALESCE(SUM(value),0) FROM activity_details"));
            result.put("varianceCards", scalar(db, "SELECT COUNT(*) FROM cards WHERE printed_rows>0 AND printed_value!=detail_value"));
            long total = metadataLong(db, "general_total_value");
            if (total == 0) total = metadataLong(db, "pdf_general_total_value");
            result.put("generalTotal", total);
            result.put("sourcePdf", metadataText(db, "source_pdf"));
            result.put("sourceYear", metadataText(db, "source_year"));
            result.put("pageCount", metadataLong(db, "pdf_page_count"));
            result.put("dataProfile", metadataText(db, "data_profile"));
        } catch (JSONException error) {
            return "{}";
        }
        return result.toString();
    }

    synchronized String searchJson(int year, String query, int offset) {
        JSONArray results = new JSONArray();
        String q = normalizeDigits(query == null ? "" : query.trim());
        if (q.isEmpty()) return results.toString();
        int safeOffset = Math.max(0, Math.min(offset, 100000));
        String like = "%" + q + "%";
        String sql = "SELECT source_page,source_slot,source_number,taxpayer_name,tax_id,info_code,detail_rows,detail_transactions,detail_value,detail_currency,printed_rows,printed_transactions,printed_value,printed_currency " +
                "FROM cards WHERE taxpayer_name LIKE ? OR source_number LIKE ? OR COALESCE(tax_id,'') LIKE ? OR CAST(source_page AS TEXT) LIKE ? " +
                "ORDER BY taxpayer_name COLLATE NOCASE,source_page,source_slot,source_number LIMIT 100 OFFSET ?";
        try (Cursor cursor = rawDatabase(year).rawQuery(sql, new String[]{like, like, like, like, String.valueOf(safeOffset)})) {
            while (cursor.moveToNext()) {
                JSONObject item = new JSONObject();
                putCursor(item, cursor, "page", "source_page");
                putCursor(item, cursor, "slot", "source_slot");
                putCursor(item, cursor, "sourceNumber", "source_number");
                putCursor(item, cursor, "name", "taxpayer_name");
                putCursor(item, cursor, "taxId", "tax_id");
                putCursor(item, cursor, "infoCode", "info_code");
                putCursor(item, cursor, "detailRows", "detail_rows");
                putCursor(item, cursor, "detailTransactions", "detail_transactions");
                putCursor(item, cursor, "detailValue", "detail_value");
                putCursor(item, cursor, "detailCurrency", "detail_currency");
                putCursor(item, cursor, "printedRows", "printed_rows");
                putCursor(item, cursor, "printedTransactions", "printed_transactions");
                putCursor(item, cursor, "printedValue", "printed_value");
                putCursor(item, cursor, "printedCurrency", "printed_currency");
                item.put("year", year);
                results.put(item);
            }
        } catch (Exception ignored) {
            return new JSONArray().toString();
        }
        return results.toString();
    }

    synchronized String cardJson(int year, int page, String slot, String sourceNumber, String taxpayerName) {
        JSONObject result = new JSONObject();
        SQLiteDatabase db = rawDatabase(year);
        String[] key = {String.valueOf(page), slot == null ? "" : slot, sourceNumber == null ? "" : sourceNumber, taxpayerName == null ? "" : taxpayerName};
        String cardSql = "SELECT source_page,source_slot,source_number,taxpayer_name,tax_id,info_code,declaration_office,fiscal_year,full_value,full_value_usd,regulatory_value,customs_duties,other_revenues,profit_tax,sales_tax,vat,detail_rows,detail_transactions,detail_value,detail_currency,printed_rows,printed_transactions,printed_value,printed_currency FROM cards WHERE source_page=? AND source_slot=? AND source_number=? AND taxpayer_name=?";
        try (Cursor c = db.rawQuery(cardSql, key)) {
            if (!c.moveToFirst()) return "{}";
            putCursor(result, c, "page", "source_page");
            putCursor(result, c, "slot", "source_slot");
            putCursor(result, c, "sourceNumber", "source_number");
            putCursor(result, c, "name", "taxpayer_name");
            putCursor(result, c, "taxId", "tax_id");
            putCursor(result, c, "infoCode", "info_code");
            putCursor(result, c, "office", "declaration_office");
            putCursor(result, c, "fiscalYear", "fiscal_year");
            putCursor(result, c, "fullValue", "full_value");
            putCursor(result, c, "fullValueUsd", "full_value_usd");
            putCursor(result, c, "regulatoryValue", "regulatory_value");
            putCursor(result, c, "customsDuties", "customs_duties");
            putCursor(result, c, "otherRevenues", "other_revenues");
            putCursor(result, c, "profitTax", "profit_tax");
            putCursor(result, c, "salesTax", "sales_tax");
            putCursor(result, c, "vat", "vat");
            putCursor(result, c, "detailRows", "detail_rows");
            putCursor(result, c, "detailTransactions", "detail_transactions");
            putCursor(result, c, "detailValue", "detail_value");
            putCursor(result, c, "detailCurrency", "detail_currency");
            putCursor(result, c, "printedRows", "printed_rows");
            putCursor(result, c, "printedTransactions", "printed_transactions");
            putCursor(result, c, "printedValue", "printed_value");
            putCursor(result, c, "printedCurrency", "printed_currency");
        } catch (Exception ignored) {
            return "{}";
        }
        try {
            result.put("year", year);
            result.put("dataProfile", metadataText(db, "data_profile"));
        } catch (JSONException ignored) { }

        JSONArray details = new JSONArray();
        String detailSql = "SELECT activity,office,fiscal_year,transaction_count,value,value_in_currency FROM activity_details WHERE source_page=? AND source_slot=? AND source_number=? AND taxpayer_name=? ORDER BY detail_id";
        try (Cursor c = db.rawQuery(detailSql, key)) {
            while (c.moveToNext()) {
                JSONObject row = new JSONObject();
                putCursor(row, c, "activity", "activity");
                putCursor(row, c, "office", "office");
                putCursor(row, c, "year", "fiscal_year");
                putCursor(row, c, "transactions", "transaction_count");
                putCursor(row, c, "value", "value");
                putCursor(row, c, "currency", "value_in_currency");
                details.put(row);
            }
        } catch (Exception ignored) { }

        JSONArray totals = new JSONArray();
        String totalSql = "SELECT summary_label,fiscal_year,transaction_count,value,value_in_currency FROM printed_totals WHERE source_page=? AND source_slot=? AND source_number=? AND taxpayer_name=? ORDER BY total_id";
        try (Cursor c = db.rawQuery(totalSql, key)) {
            while (c.moveToNext()) {
                JSONObject row = new JSONObject();
                putCursor(row, c, "label", "summary_label");
                putCursor(row, c, "year", "fiscal_year");
                putCursor(row, c, "transactions", "transaction_count");
                putCursor(row, c, "value", "value");
                putCursor(row, c, "currency", "value_in_currency");
                totals.put(row);
            }
        } catch (Exception ignored) { }
        try {
            result.put("details", details);
            result.put("totals", totals);
        } catch (JSONException ignored) { }
        return result.toString();
    }

    private long scalar(SQLiteDatabase db, String sql) {
        try (Cursor c = db.rawQuery(sql, null)) { return c.moveToFirst() ? c.getLong(0) : 0L; }
    }

    private long metadataLong(SQLiteDatabase db, String key) {
        try (Cursor c = db.rawQuery("SELECT value FROM metadata WHERE key=?", new String[]{key})) {
            return c.moveToFirst() ? Long.parseLong(c.getString(0)) : 0L;
        } catch (Exception ignored) { return 0L; }
    }

    private String metadataText(SQLiteDatabase db, String key) {
        try (Cursor c = db.rawQuery("SELECT value FROM metadata WHERE key=?", new String[]{key})) {
            return c.moveToFirst() ? c.getString(0) : "";
        } catch (Exception ignored) { return ""; }
    }

    private void putCursor(JSONObject target, Cursor cursor, String jsonName, String column) throws JSONException {
        int index = cursor.getColumnIndex(column);
        if (index < 0 || cursor.isNull(index)) target.put(jsonName, JSONObject.NULL);
        else if (cursor.getType(index) == Cursor.FIELD_TYPE_INTEGER) target.put(jsonName, cursor.getLong(index));
        else target.put(jsonName, cursor.getString(index));
    }

    private void normalizeDigitsToBuilder(StringBuilder result, char ch) {
        if (ch >= '\u0660' && ch <= '\u0669') ch = (char) ('0' + (ch - '\u0660'));
        else if (ch >= '\u06F0' && ch <= '\u06F9') ch = (char) ('0' + (ch - '\u06F0'));
        result.append(ch);
    }

    private String normalizeDigits(String value) {
        StringBuilder result = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) normalizeDigitsToBuilder(result, value.charAt(i));
        return result.toString();
    }

    private void closeDatabase(int year) {
        SQLiteDatabase db = openDatabases.remove(year);
        if (db != null && db.isOpen()) db.close();
    }

    private void copy(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int count;
        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
    }

    synchronized void close() {
        for (SQLiteDatabase db : openDatabases.values()) {
            if (db != null && db.isOpen()) db.close();
        }
        openDatabases.clear();
    }
}

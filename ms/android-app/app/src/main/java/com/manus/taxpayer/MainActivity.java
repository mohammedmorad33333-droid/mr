package com.manus.taxpayer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.view.Gravity;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

public final class MainActivity extends Activity {
    private static final int CREATE_DOCUMENT_REQUEST = 4107;
    private static final int OPEN_DATABASE_REQUEST = 4108;

    private WebView webView;
    private FrameLayout root;
    private LocalDatabase localDatabase;
    private String pendingExport;
    private int pendingExportYear;
    private File pendingImportFile;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.rgb(23, 50, 77));
        getWindow().setNavigationBarColor(Color.rgb(23, 50, 77));
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(247, 245, 239));
        TextView opening = new TextView(this);
        opening.setText("يجري تجهيز قواعد السنوات على الهاتف…");
        opening.setTextColor(Color.rgb(23, 50, 77));
        opening.setTextSize(16);
        opening.setGravity(Gravity.CENTER);
        opening.setPadding(30, 30, 30, 30);
        ProgressBar progress = new ProgressBar(this);
        FrameLayout.LayoutParams progressParams = new FrameLayout.LayoutParams(72, 72, Gravity.CENTER_HORIZONTAL | Gravity.CENTER_VERTICAL);
        progressParams.topMargin = 135;
        root.addView(opening, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(progress, progressParams);
        setContentView(root);
        new Thread(() -> {
            try {
                LocalDatabase ready = new LocalDatabase(getApplicationContext());
                runOnUiThread(() -> openApp(ready));
            } catch (Exception error) {
                runOnUiThread(() -> showStartupError(error));
            }
        }, "local-database-init").start();
    }

    private void openApp(LocalDatabase database) {
        localDatabase = database;
        webView = new WebView(this);
        webView.setBackgroundColor(Color.rgb(247, 245, 239));
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(false);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        webView.addJavascriptInterface(new LocalBridge(), "App");
        webView.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                return !url.startsWith("file:///android_asset/");
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return !url.startsWith("file:///android_asset/");
            }
        });
        root.removeAllViews();
        root.addView(webView, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        webView.loadUrl("file:///android_asset/index.html");
    }

    private void showStartupError(Exception error) {
        TextView message = new TextView(this);
        message.setText("تعذر تجهيز قواعد البيانات المحلية. لم تُرسل أي بيانات إلى الإنترنت. أعد تثبيت التطبيق أو تحقق من ملفات قاعدة البيانات المرفقة.");
        message.setTextColor(Color.rgb(23, 50, 77));
        message.setTextSize(17);
        message.setGravity(Gravity.CENTER);
        message.setPadding(28, 28, 28, 28);
        root.removeAllViews();
        root.addView(message, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private final class LocalBridge {
        @JavascriptInterface public String getYears() {
            return localDatabase == null ? "[]" : localDatabase.yearsJson();
        }
        @JavascriptInterface public int getCurrentYear() {
            return localDatabase == null ? 2026 : localDatabase.currentYear();
        }
        @JavascriptInterface public void setCurrentYear(int year) {
            if (localDatabase == null) return;
            try {
                localDatabase.setCurrentYear(year);
            } catch (Exception error) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "السنة المحددة غير متاحة أو أن قاعدة بياناتها غير صالحة", Toast.LENGTH_LONG).show());
            }
        }
        @JavascriptInterface public String getStats(int year) {
            return localDatabase == null ? "{}" : localDatabase.statsJson(year);
        }
        @JavascriptInterface public String searchCards(int year, String query, int offset) {
            return localDatabase == null ? "[]" : localDatabase.searchJson(year, query, offset);
        }
        @JavascriptInterface public String loadCard(int year, int page, String slot, String sourceNumber, String taxpayerName) {
            return localDatabase == null ? "{}" : localDatabase.cardJson(year, page, slot, sourceNumber, taxpayerName);
        }
        @JavascriptInterface public void addYear() {
            runOnUiThread(MainActivity.this::requestYearDatabase);
        }
        @JavascriptInterface public void exportData(String kind) {
            if (!("details".equals(kind) || "totals".equals(kind) || "sql".equals(kind) || "backup".equals(kind))) return;
            runOnUiThread(() -> requestExport(kind));
        }
        @JavascriptInterface public void printReport() {
            runOnUiThread(MainActivity.this::startPrint);
        }
    }

    private void requestYearDatabase() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_TITLE, "اختر قاعدة بيانات السنة بصيغة SQLite .db");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, OPEN_DATABASE_REQUEST);
        } catch (Exception error) {
            Toast.makeText(this, "تعذر فتح مدير الملفات", Toast.LENGTH_LONG).show();
        }
    }

    private void receiveYearDatabase(Uri uri) {
        File staged = null;
        try {
            staged = File.createTempFile("year_database_", ".db", getCacheDir());
            try (InputStream input = getContentResolver().openInputStream(uri);
                 FileOutputStream output = new FileOutputStream(staged)) {
                if (input == null) throw new IllegalStateException("Cannot read the selected file");
                copy(input, output);
                output.getFD().sync();
            }

            int year = localDatabase.inspectDatabaseYear(staged);
            if (localDatabase.hasYear(year)) {
                pendingImportFile = staged;
                new AlertDialog.Builder(this)
                        .setTitle("السنة " + year + " موجودة بالفعل")
                        .setMessage("هل تريد استبدال قاعدة بيانات هذه السنة؟ ستُحفظ بقية السنوات دون تغيير.")
                        .setNegativeButton("إلغاء", (dialog, which) -> clearPendingImport())
                        .setPositiveButton("استبدال", (dialog, which) -> installPendingImport(true))
                        .setOnCancelListener(dialog -> clearPendingImport())
                        .show();
            } else {
                pendingImportFile = staged;
                installPendingImport(false);
            }
        } catch (Exception error) {
            if (staged != null) staged.delete();
            Toast.makeText(this, importErrorMessage(error), Toast.LENGTH_LONG).show();
        }
    }

    private void installPendingImport(boolean replaceExisting) {
        File file = pendingImportFile;
        pendingImportFile = null;
        if (file == null) return;
        try {
            int year = localDatabase.installDatabase(file, replaceExisting);
            if (webView != null) webView.evaluateJavascript("window.refreshYearList(" + year + ")", null);
            Toast.makeText(this, "تمت إضافة بيانات سنة " + year + " بنجاح", Toast.LENGTH_LONG).show();
        } catch (Exception error) {
            Toast.makeText(this, importErrorMessage(error), Toast.LENGTH_LONG).show();
        } finally {
            file.delete();
        }
    }

    private void clearPendingImport() {
        if (pendingImportFile != null) {
            pendingImportFile.delete();
            pendingImportFile = null;
        }
    }

    private String importErrorMessage(Exception error) {
        String message = error.getMessage();
        if (message != null && message.startsWith("YEAR_ALREADY_EXISTS:")) return "هذه السنة موجودة بالفعل. اختر استبدالها من نافذة التأكيد.";
        if (message != null && message.contains("source_year")) return "الملف لا يحتوي على رقم سنة صحيح داخل metadata.source_year.";
        if (message != null && message.contains("not compatible")) return "بنية قاعدة البيانات غير متوافقة مع التطبيق. استخدم أداة بناء قواعد السنوات المرفقة.";
        return "تعذر استيراد قاعدة البيانات. تأكد من اختيار ملف SQLite صحيح ومكتمل.";
    }

    private void requestExport(String kind) {
        pendingExport = kind;
        pendingExportYear = localDatabase.currentYear();
        String suffix = "_" + pendingExportYear;
        String title;
        String mime;
        if ("details".equals(kind)) { title = "تفاصيل_الأنشطة" + suffix + "_Access.csv"; mime = "text/csv"; }
        else if ("totals".equals(kind)) { title = "الإجماليات_المطبوعة" + suffix + "_Access.csv"; mime = "text/csv"; }
        else if ("sql".equals(kind)) { title = "استعلامات_Access" + suffix + ".sql"; mime = "text/plain"; }
        else { title = "نسخة_قاعدة_البيانات" + suffix + ".db"; mime = "application/octet-stream"; }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mime);
        intent.putExtra(Intent.EXTRA_TITLE, title);
        try {
            startActivityForResult(intent, CREATE_DOCUMENT_REQUEST);
        } catch (Exception error) {
            pendingExport = null;
            Toast.makeText(this, "تعذر فتح نافذة حفظ الملف", Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == OPEN_DATABASE_REQUEST) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) receiveYearDatabase(data.getData());
            return;
        }
        if (requestCode != CREATE_DOCUMENT_REQUEST) return;
        String kind = pendingExport;
        int year = pendingExportYear;
        pendingExport = null;
        if (resultCode != RESULT_OK || data == null || data.getData() == null || kind == null) return;
        Uri uri = data.getData();
        try (OutputStream output = getContentResolver().openOutputStream(uri, "w")) {
            if (output == null) throw new IllegalStateException("Cannot open selected output");
            if ("details".equals(kind)) writeCsv(output, true, year);
            else if ("totals".equals(kind)) writeCsv(output, false, year);
            else if ("sql".equals(kind)) copyAsset("data/AccessQueries.sql", output);
            else copyDatabase(output, year);
            Toast.makeText(this, "تم حفظ بيانات سنة " + year + " في الموقع الذي اخترته", Toast.LENGTH_LONG).show();
        } catch (Exception error) {
            Toast.makeText(this, "تعذر إنشاء الملف؛ تحقق من مساحة التخزين ثم أعد المحاولة", Toast.LENGTH_LONG).show();
        }
    }

    private void writeCsv(OutputStream output, boolean details, int year) throws Exception {
        String sql;
        if (details) {
            sql = "SELECT source_number AS SourceNumber,source_page AS SourcePage,taxpayer_name AS TaxpayerName,tax_id AS TaxID,info_code AS InfoCode,activity AS Activity,office AS Office,fiscal_year AS FiscalYear,transaction_count AS TransactionCount,value AS Value,value_in_currency AS ValueInCurrency,source_slot AS SourceSlot FROM activity_details ORDER BY source_page,source_slot,source_number,detail_id";
        } else {
            sql = "SELECT source_number AS SourceNumber,source_page AS SourcePage,taxpayer_name AS TaxpayerName,tax_id AS TaxID,info_code AS InfoCode,summary_label AS SummaryLabel,fiscal_year AS FiscalYear,transaction_count AS TransactionCount,value AS Value,value_in_currency AS ValueInCurrency,source_slot AS SourceSlot FROM printed_totals ORDER BY source_page,source_slot,source_number,total_id";
        }
        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8));
             android.database.Cursor cursor = localDatabase.rawDatabase(year).rawQuery(sql, null)) {
            writer.write('\uFEFF');
            writeCsvRow(writer, cursor.getColumnNames());
            while (cursor.moveToNext()) {
                String[] row = new String[cursor.getColumnCount()];
                for (int i = 0; i < cursor.getColumnCount(); i++) row[i] = cursor.isNull(i) ? "" : cursor.getString(i);
                writeCsvRow(writer, row);
            }
            writer.flush();
        }
    }

    private void writeCsvRow(BufferedWriter writer, String[] row) throws Exception {
        for (int i = 0; i < row.length; i++) {
            if (i > 0) writer.write(',');
            String value = row[i] == null ? "" : row[i];
            if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
                writer.write('"');
                writer.write(value.replace("\"", "\"\""));
                writer.write('"');
            } else writer.write(value);
        }
        writer.write("\r\n");
    }

    private void copyAsset(String path, OutputStream output) throws Exception {
        try (InputStream input = getAssets().open(path)) {
            copy(input, output);
        }
    }

    private void copyDatabase(OutputStream output, int year) throws Exception {
        File source = localDatabase.databaseFileForYear(year);
        try (FileInputStream input = new FileInputStream(source)) {
            copy(input, output);
        }
    }

    private void copy(InputStream input, OutputStream output) throws Exception {
        byte[] buffer = new byte[64 * 1024];
        int count;
        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
    }

    private void startPrint() {
        if (webView == null) return;
        PrintManager printManager = (PrintManager) getSystemService(PRINT_SERVICE);
        if (printManager == null) {
            Toast.makeText(this, "خدمة الطباعة غير متاحة على هذا الهاتف", Toast.LENGTH_LONG).show();
            return;
        }
        PrintAttributes attributes = new PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setResolution(new PrintAttributes.Resolution("report", "Report", 300, 300))
                .setMinMargins(new PrintAttributes.Margins(250, 250, 250, 250))
                .build();
        printManager.print("تقرير بطاقة المكلف", webView.createPrintDocumentAdapter("تقرير بطاقة المكلف"), attributes);
    }

    @Override public void onBackPressed() {
        if (webView == null) { super.onBackPressed(); return; }
        webView.evaluateJavascript("window.handleAndroidBack ? window.handleAndroidBack() : false", value -> {
            if (!"true".equals(value)) finish();
        });
    }

    @Override protected void onDestroy() {
        clearPendingImport();
        if (webView != null) {
            webView.removeJavascriptInterface("App");
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        if (localDatabase != null) localDatabase.close();
        super.onDestroy();
    }
}

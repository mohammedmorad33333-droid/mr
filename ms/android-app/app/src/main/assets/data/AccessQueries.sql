/* استعلامات Microsoft Access — بنية مشتركة لقاعدة السنة المحددة
   استورد ملفات CSV الخاصة بالسنة المختارة قبل تشغيل الاستعلامات.
   جدول التفاصيل: ActivityDetails. جدول الإجماليات المطبوعة: PrintedCardTotals.
   استورد ملفي CSV أولا مع استخدام الصف الأول كرؤوس أعمدة.
   لا تجمع PrintedCardTotals مع ActivityDetails؛ الإجماليات مكررة حسابيا داخل التفاصيل. */

/* qryTotals: إجمالي سجلات تفاصيل الأنشطة */
SELECT Count(*) AS DetailRowCount,
       Sum([TransactionCount]) AS TotalTransactions,
       Sum([Value]) AS TotalValue
FROM [ActivityDetails];

/* qryByActivity: ملخص النشاط دون مضاعفة الإجماليات المطبوعة */
SELECT [Activity],
       Count(*) AS DetailRowCount,
       Sum([TransactionCount]) AS TotalTransactions,
       Sum([Value]) AS TotalValue
FROM [ActivityDetails]
GROUP BY [Activity]
ORDER BY Sum([Value]) DESC;

/* qryTop50ByValue: أعلى 50 صف نشاط حسب القيمة */
SELECT TOP 50 [SourceNumber], [SourcePage], [SourceSlot], [TaxpayerName], [TaxID],
       [Activity], [TransactionCount], [Value], [ValueInCurrency]
FROM [ActivityDetails]
ORDER BY [Value] DESC;

/* qrySearchTaxpayer: البحث باسم المكلف */
PARAMETERS [أدخل جزءا من اسم المكلف] Text (255);
SELECT [SourceNumber], [SourcePage], [SourceSlot], [TaxpayerName], [TaxID], [Activity],
       [Office], [FiscalYear], [TransactionCount], [Value], [ValueInCurrency]
FROM [ActivityDetails]
WHERE [TaxpayerName] Like "*" & [أدخل جزءا من اسم المكلف] & "*"
ORDER BY [TaxpayerName];

/* qryBySourcePage: مراجعة المصدر حسب رقم الصفحة */
SELECT [SourcePage], Count(*) AS DetailRowCount,
       Sum([TransactionCount]) AS TotalTransactions,
       Sum([Value]) AS TotalValue
FROM [ActivityDetails]
GROUP BY [SourcePage]
ORDER BY [SourcePage];

/* qryTaxpayerCardLines: تفاصيل بطاقة مكلف واحد عبر معايير المصدر المطبوعة */
PARAMETERS [أدخل رقم الصفحة] Long, [أدخل رقم المصدر كما طبع] Text (12), [أدخل موضع البطاقة] Text (20), [أدخل اسم المكلف كما طبع] Text (255);
SELECT [SourcePage], [SourceNumber], [TaxpayerName], [TaxID], [InfoCode],
       [Activity], [Office], [FiscalYear], [TransactionCount], [Value], [ValueInCurrency], [SourceSlot]
FROM [ActivityDetails]
WHERE [SourcePage]=[أدخل رقم الصفحة]
  AND [SourceNumber]=[أدخل رقم المصدر كما طبع]
  AND [SourceSlot]=[أدخل موضع البطاقة]
  AND [TaxpayerName]=[أدخل اسم المكلف كما طبع]
ORDER BY [Activity];

/* qryAllTaxpayerCards: مصدر التقرير الرئيسي، صف واحد لكل نشاط دون ربط الإجمالي المطبوع */
SELECT [SourcePage], [SourceNumber], [TaxpayerName], [TaxID], [InfoCode], [Activity], [Office],
       [FiscalYear], [TransactionCount], [Value], [ValueInCurrency], [SourceSlot]
FROM [ActivityDetails]
ORDER BY [SourcePage], [SourceSlot], [SourceNumber], [TaxpayerName], [Activity];

/* qryPrintedTotalsForCardReport: مصدر مستقل للتقرير الفرعي؛ صفوف الإجمالي كما طُبعت */
SELECT [SourcePage], [SourceSlot], [SourceNumber], [TaxpayerName], [SummaryLabel], [FiscalYear],
       [TransactionCount] AS PrintedTotalTransactions, [Value] AS PrintedTotalValue,
       [ValueInCurrency] AS PrintedTotalValueInCurrency
FROM [PrintedCardTotals]
ORDER BY [SourcePage], [SourceSlot], [SourceNumber], [TaxpayerName];

/* qryDetailsByTaxpayer: تجميع الأنشطة لكل بطاقة؛ مفتاح الربط مركب من حقول PDF */
SELECT [SourcePage], [SourceSlot], [SourceNumber], [TaxpayerName],
       Sum([TransactionCount]) AS DetailTransactions,
       Sum([Value]) AS DetailValue,
       Sum([ValueInCurrency]) AS DetailValueInCurrency
FROM [ActivityDetails]
GROUP BY [SourcePage], [SourceSlot], [SourceNumber], [TaxpayerName];

/* احفظ الاستعلام السابق باسم qryDetailsByTaxpayer، ثم أنشئ qryComparePrintedTotals */
SELECT [PrintedCardTotals].[SourcePage], [PrintedCardTotals].[SourceSlot], [PrintedCardTotals].[SourceNumber],
       [PrintedCardTotals].[TaxpayerName], [PrintedCardTotals].[TransactionCount] AS PrintedTransactions,
       [qryDetailsByTaxpayer].[DetailTransactions], [PrintedCardTotals].[Value] AS PrintedValue,
       [qryDetailsByTaxpayer].[DetailValue],
       [PrintedCardTotals].[Value]-[qryDetailsByTaxpayer].[DetailValue] AS Difference
FROM [PrintedCardTotals]
INNER JOIN [qryDetailsByTaxpayer]
ON ([PrintedCardTotals].[SourcePage]=[qryDetailsByTaxpayer].[SourcePage])
AND ([PrintedCardTotals].[SourceSlot]=[qryDetailsByTaxpayer].[SourceSlot])
AND ([PrintedCardTotals].[SourceNumber]=[qryDetailsByTaxpayer].[SourceNumber])
AND ([PrintedCardTotals].[TaxpayerName]=[qryDetailsByTaxpayer].[TaxpayerName]);

/* qryMissingRequired: فحص تفاصيل ناقصة */
SELECT [SourcePage], [SourceSlot], [SourceNumber], [TaxpayerName], [Activity],
       [FiscalYear], [TransactionCount], [Value]
FROM [ActivityDetails]
WHERE Nz([TaxpayerName],"")=""
   OR Nz([Activity],"")=""
   OR Nz([FiscalYear],"")=""
   OR IsNull([TransactionCount])
   OR IsNull([Value]);

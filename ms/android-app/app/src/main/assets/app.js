'use strict';

const $ = (id) => document.getElementById(id);
const numberFormat = new Intl.NumberFormat('en-US', { maximumFractionDigits: 0 });
let queryText = '';
let currentOffset = 0;
let currentResultCount = 0;
let selectedYear = 2026;

function formatted(value) {
  if (value === null || value === undefined || value === '') return '';
  const number = Number(value);
  return Number.isFinite(number) ? numberFormat.format(number) : String(value);
}

function textElement(tag, className, value) {
  const element = document.createElement(tag);
  if (className) element.className = className;
  element.textContent = value === null || value === undefined ? '' : String(value);
  return element;
}

function setVisible(element, visible) {
  element.hidden = !visible;
}

function slotLabel(slot) {
  const match = /^(Left|Right)-(\d+)$/i.exec(String(slot || ''));
  if (!match) return String(slot || '');
  return `${match[1].toLowerCase() === 'left' ? 'الجهة اليسرى' : 'الجهة اليمنى'} · ${match[2]}`;
}

function nativeAvailable() {
  return typeof window.App !== 'undefined';
}

function updateYearLabels() {
  $('brand-subtitle').textContent = `قاعدة بيانات مستقلة لسنة ${selectedYear}`;
  $('year-status').textContent = `السنة النشطة: ${selectedYear}. البحث والتقارير والتصدير تخص هذه السنة فقط. لإضافة سنة اختر ملف قاعدة SQLite متوافقًا بصيغة .db.`;
  document.title = `سجلّ المكلفين ${selectedYear}`;
}

function loadYears(preferredYear) {
  if (!nativeAvailable()) return;
  try {
    const years = JSON.parse(App.getYears()).map(Number).filter((year) => Number.isInteger(year) && year >= 1000 && year <= 9999);
    const selector = $('year-select');
    selector.replaceChildren();
    for (const year of years) {
      const option = document.createElement('option');
      option.value = String(year);
      option.textContent = String(year);
      selector.append(option);
    }
    const requested = Number(preferredYear || App.getCurrentYear());
    selectedYear = years.includes(requested) ? requested : (years[0] || 2026);
    selector.value = String(selectedYear);
    if (years.length === 0) {
      $('year-status').textContent = 'لا توجد قواعد سنوات صالحة في الهاتف.';
      return;
    }
    App.setCurrentYear(selectedYear);
    updateYearLabels();
    loadStats();
  } catch (_) {
    $('year-status').textContent = 'تعذر تحميل قائمة السنوات المتاحة.';
  }
}

function loadStats() {
  if (!nativeAvailable()) return;
  try {
    const stats = JSON.parse(App.getStats(selectedYear));
    $('stat-cards').textContent = formatted(stats.cards);
    $('stat-details').textContent = formatted(stats.details);
    $('stat-totals').textContent = formatted(stats.printedTotals);
    if (stats.generalTotal !== undefined && stats.detailValue !== undefined && Number(stats.generalTotal) > 0) {
      const difference = Number(stats.detailValue) - Number(stats.generalTotal);
      const cardText = difference >= 0
        ? `مجموع تفاصيل الأنشطة أعلى من الإجمالي العام المطبوع بمقدار ${formatted(difference)}.`
        : `مجموع تفاصيل الأنشطة أقل من الإجمالي العام المطبوع بمقدار ${formatted(Math.abs(difference))}.`;
      $('recon-summary').textContent = cardText;
      $('recon-detail').textContent = `الإجمالي العام المطبوع: ${formatted(stats.generalTotal)} · مجموع التفاصيل: ${formatted(stats.detailValue)} · بطاقات لها فروق بين الإجمالي المطبوع وتفاصيلها: ${formatted(stats.varianceCards)}.`;
      setVisible($('reconciliation'), true);
    } else {
      setVisible($('reconciliation'), false);
    }
  } catch (_) {
    $('stat-cards').textContent = '—';
  }
}

function renderResults(rows, append) {
  const list = $('results-list');
  if (!append) list.replaceChildren();
  currentResultCount = rows.length;
  if (!append && rows.length === 0) {
    $('empty-state').textContent = queryText ? 'لا توجد بطاقة مطابقة لعبارة البحث في سنة ' + selectedYear + '.' : 'اكتب كلمة البحث لعرض البطاقات المطابقة.';
    setVisible($('empty-state'), true);
    $('result-count').textContent = '';
    setVisible($('more-button'), false);
    return;
  }
  setVisible($('empty-state'), false);
  const fragment = document.createDocumentFragment();
  for (const row of rows) {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'result-card';
    const top = document.createElement('div');
    top.className = 'result-top';
    top.append(textElement('h3', 'result-name', row.name || ''));
    top.append(textElement('span', 'result-arrow', '‹'));
    button.append(top);

    const references = document.createElement('div');
    references.className = 'result-ref';
    references.append(textElement('span', 'ref-chip', `السنة: ${row.year || selectedYear}`));
    references.append(textElement('span', 'ref-chip', `رقم المصدر: ${row.sourceNumber || ''}`));
    references.append(textElement('span', 'ref-chip', `صفحة PDF: ${formatted(row.page)}`));
    references.append(textElement('span', 'ref-chip', `موضع البطاقة: ${slotLabel(row.slot)}`));
    if (row.taxId) references.append(textElement('span', 'ref-chip', `الرقم الضريبي: ${row.taxId}`));
    button.append(references);

    const metrics = document.createElement('div');
    metrics.className = 'result-stats';
    const rowsMetric = textElement('span', '', '');
    rowsMetric.append(document.createTextNode('أسطر النشاط'));
    rowsMetric.append(textElement('strong', '', formatted(row.detailRows)));
    metrics.append(rowsMetric);
    const valueMetric = textElement('span', '', '');
    valueMetric.append(document.createTextNode('مجموع التفاصيل'));
    valueMetric.append(textElement('strong', '', formatted(row.detailValue)));
    metrics.append(valueMetric);
    if (row.printedRows > 0 && row.printedValue !== null) {
      const printedMetric = textElement('span', '', '');
      printedMetric.append(document.createTextNode('الإجمالي المطبوع'));
      printedMetric.append(textElement('strong', '', formatted(row.printedValue)));
      metrics.append(printedMetric);
    }
    button.append(metrics);
    button.addEventListener('click', () => openCard(row));
    fragment.append(button);
  }
  list.append(fragment);
  const totalLoaded = append ? list.children.length : rows.length;
  $('result-count').textContent = `${formatted(totalLoaded)} نتيجة معروضة · سنة ${selectedYear}`;
  setVisible($('more-button'), rows.length === 100);
}

function runSearch(append) {
  if (!nativeAvailable()) return;
  if (!append) currentOffset = 0;
  try {
    const rows = JSON.parse(App.searchCards(selectedYear, queryText, currentOffset));
    renderResults(rows, append);
  } catch (_) {
    renderResults([], false);
  }
}

function identityField(label, value) {
  if (value === null || value === undefined || value === '') return null;
  const item = document.createElement('div');
  item.className = 'identity-item';
  item.append(textElement('span', '', label));
  item.append(textElement('b', '', value));
  return item;
}

function activityField(label, value) {
  const item = document.createElement('div');
  item.className = 'activity-field';
  item.append(textElement('span', '', label));
  item.append(textElement('b', '', value === null || value === undefined ? '' : formattedIfNumber(value)));
  return item;
}

function formattedIfNumber(value) {
  if (value === '') return '';
  const number = Number(value);
  return Number.isFinite(number) ? formatted(number) : String(value);
}

function openCard(summary) {
  if (!nativeAvailable()) return;
  try {
    const card = JSON.parse(App.loadCard(selectedYear, Number(summary.page), String(summary.slot || ''), String(summary.sourceNumber || ''), String(summary.name || '')));
    if (!card || !card.name) {
      setVisible($('report-error'), true);
      setVisible($('report-view'), true);
      setVisible($('home-view'), false);
      return;
    }
    fillReport(card);
    setVisible($('report-error'), false);
    setVisible($('home-view'), false);
    setVisible($('report-view'), true);
    window.scrollTo(0, 0);
  } catch (_) {
    setVisible($('report-error'), true);
    setVisible($('report-view'), true);
    setVisible($('home-view'), false);
  }
}

function fillReport(card) {
  $('report-name').textContent = card.name || '';
  $('report-ref').textContent = `السنة ${card.year || selectedYear} · صفحة ${formatted(card.page)} · رقم المصدر ${card.sourceNumber || ''} · ${slotLabel(card.slot)}`;
  $('report-brand-year').textContent = `تقرير سجل المكلفين لسنة ${card.year || selectedYear}`;
  const isCustoms = card.dataProfile === 'customs';
  setVisible($('customs-section'), isCustoms);
  $('report-customs-source').textContent = `مصدر بيانات سنة ${card.year || selectedYear}`;

  const identities = $('identity-fields');
  identities.replaceChildren();
  const fields = [
    identityField('الرقم الضريبي', card.taxId),
    identityField('الرمز المعلوماتي', card.infoCode)
  ].filter(Boolean);
  for (const field of fields) identities.append(field);

  $('report-detail-count').textContent = formatted(card.detailRows);
  $('report-transactions').textContent = formatted(card.detailTransactions);
  $('report-value').textContent = formatted(card.detailValue);
  const customsFields = $('customs-fields');
  customsFields.replaceChildren();
  if (isCustoms) {
    const customs = [
      ['مكتب البيان', card.office],
      ['سنة البيان', card.fiscalYear],
      ['القيمة بالكامل', card.fullValue],
      ['القيمة بالكامل بالدولار', card.fullValueUsd],
      ['القيمة الرقابية', card.regulatoryValue],
      ['الرسوم الجمركية', card.customsDuties],
      ['العوائد الأخرى', card.otherRevenues],
      ['ضريبة الأرباح', card.profitTax],
      ['ضريبة المبيعات', card.salesTax],
      ['ضريبة القيمة المضافة', card.vat]
    ];
    for (const [label, value] of customs) {
      if (value === null || value === undefined || value === '') continue;
      customsFields.append(activityField(label, value));
    }
  }

  const totals = Array.isArray(card.totals) ? card.totals : [];
  const hasPrintedTotal = Number(card.printedRows || 0) > 0;
  setVisible($('printed-total-metric'), hasPrintedTotal);
  setVisible($('printed-transactions-metric'), hasPrintedTotal && card.printedTransactions !== null && card.printedTransactions !== undefined);
  setVisible($('printed-currency-metric'), hasPrintedTotal && card.printedCurrency !== null && card.printedCurrency !== undefined);
  if (hasPrintedTotal) {
    $('report-printed-value').textContent = formatted(card.printedValue);
    $('report-printed-transactions').textContent = formatted(card.printedTransactions);
    $('report-printed-currency').textContent = formatted(card.printedCurrency);
  }
  setVisible($('printed-lines-section'), totals.length > 0);
  const printedList = $('printed-lines-list');
  printedList.replaceChildren();
  for (const total of totals) {
    const item = document.createElement('article');
    item.className = 'activity-item';
    item.append(textElement('h3', 'activity-title', total.label || ''));
    const grid = document.createElement('div');
    grid.className = 'activity-grid';
    const printedFields = [
      ['السنة المالية', total.year],
      ['عدد العمليات', total.transactions],
      ['القيمة كما طُبعت', total.value],
      ['القيمة بالعملة', total.currency]
    ];
    for (const [label, value] of printedFields) {
      if (value === null || value === undefined || value === '') continue;
      grid.append(activityField(label, value));
    }
    item.append(grid);
    printedList.append(item);
  }
  if (hasPrintedTotal && card.printedValue !== null && card.printedValue !== undefined) {
    const difference = Number(card.printedValue) - Number(card.detailValue || 0);
    const differenceBox = $('card-difference');
    differenceBox.textContent = difference === 0
      ? 'الإجمالي المطبوع يساوي مجموع تفاصيل الأنشطة لهذه البطاقة.'
      : `الفرق كما حُسب من المصدر: الإجمالي المطبوع − مجموع التفاصيل = ${difference > 0 ? '+' : ''}${formatted(difference)}. لم يُعدّل أي رقم.`;
    setVisible(differenceBox, true);
  } else {
    setVisible($('card-difference'), false);
  }

  const years = [...new Set((card.details || []).map((row) => row.year).filter(Boolean))];
  $('report-year').textContent = years.length ? `السنة المالية: ${years.join('، ')}` : `السنة: ${card.year || selectedYear}`;
  const list = $('activity-list');
  list.replaceChildren();
  for (const row of (card.details || [])) {
    const item = document.createElement('article');
    item.className = 'activity-item';
    item.append(textElement('h3', 'activity-title', row.activity || ''));
    const grid = document.createElement('div');
    grid.className = 'activity-grid';
    const values = [
      ['المكتب', row.office],
      ['السنة المالية', row.year],
      ['عدد العمليات', row.transactions],
      ['القيمة كما طُبعت', row.value],
      ['القيمة بالعملة', row.currency]
    ];
    for (const [label, value] of values) {
      if (value === null || value === undefined || value === '') continue;
      grid.append(activityField(label, value));
    }
    item.append(grid);
    list.append(item);
  }
}

function showHome() {
  setVisible($('report-view'), false);
  setVisible($('home-view'), true);
  window.scrollTo(0, 0);
}

window.handleAndroidBack = function () {
  if (!$('report-view').hidden) {
    showHome();
    return true;
  }
  return false;
};

window.refreshYearList = function (newYear) {
  loadYears(Number(newYear));
  queryText = '';
  currentOffset = 0;
  $('search-input').value = '';
  renderResults([], false);
  $('year-status').textContent = `تمت إضافة سنة ${Number(newYear)}. كل بيانات السنوات الأخرى بقيت منفصلة.`;
};

$('year-select').addEventListener('change', () => {
  const year = Number($('year-select').value);
  if (!Number.isInteger(year)) return;
  selectedYear = year;
  if (nativeAvailable()) App.setCurrentYear(year);
  queryText = '';
  currentOffset = 0;
  $('search-input').value = '';
  renderResults([], false);
  loadStats();
  updateYearLabels();
  showHome();
});
$('add-year-button').addEventListener('click', () => nativeAvailable() && App.addYear());
$('search-form').addEventListener('submit', (event) => {
  event.preventDefault();
  queryText = $('search-input').value.trim();
  currentOffset = 0;
  runSearch(false);
});
$('more-button').addEventListener('click', () => {
  currentOffset += 100;
  runSearch(true);
});
$('back-button').addEventListener('click', showHome);
$('print-button').addEventListener('click', () => nativeAvailable() && App.printReport());
for (const button of document.querySelectorAll('[data-export]')) {
  button.addEventListener('click', () => nativeAvailable() && App.exportData(button.dataset.export));
}

loadYears();

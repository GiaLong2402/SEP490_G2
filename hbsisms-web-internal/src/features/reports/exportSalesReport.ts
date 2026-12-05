import type { SalesReport } from './types';

function escXml(value: string | number | null | undefined) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

type Style =
  | 'title'
  | 'section'
  | 'header'
  | 'label'
  | 'text'
  | 'money'
  | 'moneyBold'
  | 'int'
  | 'pct'
  | 'muted';

function cell(value: string | number | null | undefined, style?: Style, type: 'String' | 'Number' = 'String') {
  const styleAttr = style ? ` ss:StyleID="${style}"` : '';
  if (type === 'Number') {
    const n = value == null || value === '' || Number.isNaN(Number(value)) ? 0 : Number(value);
    return `<Cell${styleAttr}><Data ss:Type="Number">${n}</Data></Cell>`;
  }
  return `<Cell${styleAttr}><Data ss:Type="String">${escXml(value ?? '')}</Data></Cell>`;
}

function emptyCell(style?: Style) {
  const styleAttr = style ? ` ss:StyleID="${style}"` : '';
  return `<Cell${styleAttr}><Data ss:Type="String"></Data></Cell>`;
}

function row(cells: string, height?: number) {
  const h = height != null ? ` ss:Height="${height}"` : '';
  return `<Row${h}>${cells}</Row>`;
}

function blankRow() {
  return row(emptyCell() + emptyCell() + emptyCell());
}

function col(width: number) {
  return `<Column ss:AutoFitWidth="0" ss:Width="${width}"/>`;
}

function sheet(name: string, columns: string, rowsXml: string) {
  return `<Worksheet ss:Name="${escXml(name)}"><Table>${columns}${rowsXml}</Table></Worksheet>`;
}

function fmtDate(iso: string | null | undefined) {
  if (!iso || iso.length < 10) return iso ?? '';
  const [y, m, d] = iso.slice(0, 10).split('-');
  return `${d}/${m}/${y}`;
}

function fmtPeriod(period: string, groupBy: 'day' | 'month') {
  if (groupBy === 'month' && /^\d{4}-\d{2}$/.test(period)) {
    const [y, m] = period.split('-');
    return `Tháng ${Number(m)}/${y}`;
  }
  return fmtDate(period);
}

function growthLabel(pct: number | null | undefined) {
  if (pct == null) return '—';
  const sign = pct > 0 ? '+' : '';
  return `${sign}${pct}%`;
}

const STYLES = `
 <Styles>
  <Style ss:ID="Default" ss:Name="Normal">
   <Alignment ss:Vertical="Center"/>
   <Font ss:FontName="Calibri" ss:Size="11"/>
  </Style>
  <Style ss:ID="title">
   <Font ss:FontName="Calibri" ss:Size="16" ss:Bold="1" ss:Color="#0F766E"/>
   <Alignment ss:Vertical="Center"/>
  </Style>
  <Style ss:ID="section">
   <Font ss:FontName="Calibri" ss:Size="12" ss:Bold="1" ss:Color="#134E4A"/>
   <Interior ss:Color="#CCFBF1" ss:Pattern="Solid"/>
   <Alignment ss:Vertical="Center"/>
  </Style>
  <Style ss:ID="header">
   <Font ss:FontName="Calibri" ss:Size="11" ss:Bold="1" ss:Color="#FFFFFF"/>
   <Interior ss:Color="#0F766E" ss:Pattern="Solid"/>
   <Alignment ss:Horizontal="Center" ss:Vertical="Center" ss:WrapText="1"/>
   <Borders>
    <Border ss:Position="Bottom" ss:LineStyle="Continuous" ss:Weight="1" ss:Color="#0D9488"/>
   </Borders>
  </Style>
  <Style ss:ID="label">
   <Font ss:FontName="Calibri" ss:Size="11" ss:Bold="1"/>
   <Alignment ss:Vertical="Center"/>
  </Style>
  <Style ss:ID="text">
   <Font ss:FontName="Calibri" ss:Size="11"/>
   <Alignment ss:Vertical="Center"/>
  </Style>
  <Style ss:ID="muted">
   <Font ss:FontName="Calibri" ss:Size="10" ss:Color="#64748B"/>
   <Alignment ss:Vertical="Center" ss:WrapText="1"/>
  </Style>
  <Style ss:ID="money">
   <Font ss:FontName="Calibri" ss:Size="11"/>
   <NumberFormat ss:Format="#,##0"/>
   <Alignment ss:Horizontal="Right" ss:Vertical="Center"/>
  </Style>
  <Style ss:ID="moneyBold">
   <Font ss:FontName="Calibri" ss:Size="11" ss:Bold="1"/>
   <NumberFormat ss:Format="#,##0"/>
   <Alignment ss:Horizontal="Right" ss:Vertical="Center"/>
  </Style>
  <Style ss:ID="int">
   <Font ss:FontName="Calibri" ss:Size="11"/>
   <NumberFormat ss:Format="#,##0"/>
   <Alignment ss:Horizontal="Right" ss:Vertical="Center"/>
  </Style>
  <Style ss:ID="pct">
   <Font ss:FontName="Calibri" ss:Size="11"/>
   <Alignment ss:Horizontal="Right" ss:Vertical="Center"/>
  </Style>
 </Styles>`;

function kpiRow(label: string, value: number, growth?: number | null, prev?: number | null) {
  return row(
    cell(label, 'label') +
      cell(value, 'moneyBold', 'Number') +
      cell(growthLabel(growth), 'pct') +
      cell(prev == null ? '—' : prev, prev == null ? 'text' : 'money', prev == null ? 'String' : 'Number'),
  );
}

/** Xuất báo cáo SpreadsheetML (.xls) — mở Excel, có style/header/định dạng tiền. */
export function downloadSalesReportExcel(report: SalesReport) {
  const seriesTitle = report.groupBy === 'month' ? 'Theo tháng' : 'Theo ngày';
  const periodCol = report.groupBy === 'month' ? 'Tháng' : 'Ngày';

  const overview = [
    row(cell('BÁO CÁO BÁN HÀNG', 'title') + emptyCell() + emptyCell() + emptyCell(), 24),
    row(cell('Hải sản Hòa Bình', 'muted') + emptyCell() + emptyCell() + emptyCell()),
    blankRow(),
    row(cell('Thông tin kỳ', 'section') + emptyCell() + emptyCell() + emptyCell(), 20),
    row(cell('Kỳ báo cáo', 'label') + cell(report.label, 'text') + emptyCell() + emptyCell()),
    row(
      cell('Từ ngày', 'label') +
        cell(fmtDate(report.fromDate), 'text') +
        cell('Đến ngày', 'label') +
        cell(fmtDate(report.toDate), 'text'),
    ),
    row(
      cell('Phạm vi', 'label') +
        cell('Đơn COMPLETED − trừ hoàn (giữ cọc vẫn tính)', 'text') +
        emptyCell() +
        emptyCell(),
    ),
    blankRow(),
    row(cell('Chỉ tiêu kỳ này', 'section') + emptyCell() + emptyCell() + emptyCell(), 20),
    row(
      cell('Chỉ tiêu', 'header') +
        cell('Giá trị (₫)', 'header') +
        cell('% vs kỳ trước', 'header') +
        cell('Kỳ trước (₫)', 'header'),
      22,
    ),
    kpiRow('Doanh thu', report.revenue, report.revenueGrowthPct, report.previousRevenue),
    kpiRow('Giá vốn (COGS)', report.cogs, null, null),
    kpiRow('Lợi nhuận gộp', report.profit, report.profitGrowthPct, report.previousProfit),
    kpiRow('Chi phí sản xuất', report.overhead, null, report.previousOverhead),
    kpiRow('Lợi nhuận ròng', report.netProfit, report.netProfitGrowthPct, report.previousNetProfit),
    kpiRow('Số đơn', report.orderCount, report.orderCountGrowthPct, report.previousOrderCount),
    kpiRow('Giá trị đơn trung bình', report.avgOrder, null, null),
    blankRow(),
    row(cell('Kỳ so sánh', 'section') + emptyCell() + emptyCell() + emptyCell(), 20),
    row(
      cell('Kỳ trước', 'label') +
        cell(
          report.previousFrom && report.previousTo
            ? `${fmtDate(report.previousFrom)} → ${fmtDate(report.previousTo)}`
            : '—',
          'text',
        ) +
        emptyCell() +
        emptyCell(),
    ),
    blankRow(),
    row(
      cell(
        report.overheadEmbeddedInCogs
          ? 'Ghi chú: Kỳ đã chốt giá vốn — lãi ròng = lãi gộp (OH đã gồm trong COGS chốt, không trừ lần 2). Top SP/khách theo lãi gộp đã trừ hoàn.'
          : 'Ghi chú: Kỳ chưa chốt hết — lãi ròng = lãi gộp − chi phí SX (chia đều theo chu kỳ chốt 25→25). Top SP/khách theo lãi gộp đã trừ hoàn.',
        'muted',
      ) +
        emptyCell() +
        emptyCell() +
        emptyCell(),
      36,
    ),
  ].join('');

  const seriesRows = [
    row(cell(`Doanh thu ${seriesTitle.toLowerCase()}`, 'title') + emptyCell() + emptyCell() + emptyCell(), 22),
    row(
      cell(`Kỳ: ${report.label} (${fmtDate(report.fromDate)} → ${fmtDate(report.toDate)})`, 'muted') +
        emptyCell() +
        emptyCell() +
        emptyCell(),
    ),
    blankRow(),
    row(
      cell(periodCol, 'header') +
        cell('Doanh thu (₫)', 'header') +
        cell('Số đơn', 'header') +
        cell('Lãi gộp (₫)', 'header'),
      22,
    ),
    ...report.series.map((p) =>
      row(
        cell(fmtPeriod(p.date, report.groupBy), 'text') +
          cell(p.revenue, 'money', 'Number') +
          cell(p.orders, 'int', 'Number') +
          cell(p.profit ?? 0, 'money', 'Number'),
      ),
    ),
    blankRow(),
    row(
      cell('Tổng', 'label') +
        cell(
          report.series.reduce((s, p) => s + p.revenue, 0),
          'moneyBold',
          'Number',
        ) +
        cell(
          report.series.reduce((s, p) => s + p.orders, 0),
          'int',
          'Number',
        ) +
        cell(
          report.series.reduce((s, p) => s + (p.profit ?? 0), 0),
          'moneyBold',
          'Number',
        ),
    ),
  ].join('');

  const productRows = [
    row(cell('Top sản phẩm theo doanh thu', 'title') + emptyCell() + emptyCell(), 22),
    row(cell(`Kỳ: ${fmtDate(report.fromDate)} → ${fmtDate(report.toDate)}`, 'muted') + emptyCell() + emptyCell()),
    blankRow(),
    row(cell('#', 'header') + cell('Sản phẩm', 'header') + cell('Doanh thu (₫)', 'header'), 22),
    ...(report.topProducts.length
      ? report.topProducts.map((r, i) =>
          row(
            cell(i + 1, 'int', 'Number') +
              cell(r.label, 'text') +
              cell(r.value, 'money', 'Number'),
          ),
        )
      : [row(cell('—', 'muted') + cell('Không có dữ liệu', 'muted') + emptyCell('muted'))]),
  ].join('');

  const customerRows = [
    row(cell('Top khách hàng theo doanh thu', 'title') + emptyCell() + emptyCell(), 22),
    row(cell(`Kỳ: ${fmtDate(report.fromDate)} → ${fmtDate(report.toDate)}`, 'muted') + emptyCell() + emptyCell()),
    blankRow(),
    row(cell('#', 'header') + cell('Khách hàng', 'header') + cell('Doanh thu (₫)', 'header'), 22),
    ...(report.topCustomers.length
      ? report.topCustomers.map((r, i) =>
          row(
            cell(i + 1, 'int', 'Number') +
              cell(r.label, 'text') +
              cell(r.value, 'money', 'Number'),
          ),
        )
      : [row(cell('—', 'muted') + cell('Không có dữ liệu', 'muted') + emptyCell('muted'))]),
  ].join('');

  const xml = `<?xml version="1.0" encoding="UTF-8"?>
<?mso-application progid="Excel.Sheet"?>
<Workbook xmlns="urn:schemas-microsoft-com:office:spreadsheet"
 xmlns:o="urn:schemas-microsoft-com:office:office"
 xmlns:x="urn:schemas-microsoft-com:office:excel"
 xmlns:ss="urn:schemas-microsoft-com:office:spreadsheet"
 xmlns:html="http://www.w3.org/TR/REC-html40">
 <DocumentProperties xmlns="urn:schemas-microsoft-com:office:office">
  <Title>Bao cao ban hang - ${escXml(report.label)}</Title>
  <Author>HBSISMS</Author>
 </DocumentProperties>
${STYLES}
${sheet('1. Tong quan', col(200) + col(140) + col(120) + col(140), overview)}
${sheet(
  report.groupBy === 'month' ? '2. Theo thang' : '2. Theo ngay',
  col(120) + col(140) + col(90) + col(140),
  seriesRows,
)}
${sheet('3. Theo san pham', col(40) + col(280) + col(140), productRows)}
${sheet('4. Theo khach hang', col(40) + col(280) + col(140), customerRows)}
</Workbook>`;

  const blob = new Blob([`\uFEFF${xml}`], { type: 'application/vnd.ms-excel;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  const stamp = `${report.fromDate.replace(/-/g, '')}-${report.toDate.replace(/-/g, '')}`;
  a.href = url;
  a.download = `bao-cao-ban-hang-${stamp}.xls`;
  a.click();
  URL.revokeObjectURL(url);
}

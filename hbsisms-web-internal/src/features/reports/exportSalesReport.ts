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
  | 'subtitle'
  | 'section'
  | 'header'
  | 'label'
  | 'text'
  | 'money'
  | 'moneyBold'
  | 'moneyAlt'
  | 'int'
  | 'intAlt'
  | 'textAlt'
  | 'totalLabel'
  | 'totalMoney'
  | 'muted'
  | 'note';

function cell(
  value: string | number | null | undefined,
  style?: Style,
  type: 'String' | 'Number' = 'String',
  mergeAcross?: number,
) {
  const styleAttr = style ? ` ss:StyleID="${style}"` : '';
  const mergeAttr = mergeAcross != null && mergeAcross > 0 ? ` ss:MergeAcross="${mergeAcross}"` : '';
  if (type === 'Number') {
    const n = value == null || value === '' || Number.isNaN(Number(value)) ? 0 : Math.round(Number(value));
    return `<Cell${styleAttr}${mergeAttr}><Data ss:Type="Number">${n}</Data></Cell>`;
  }
  return `<Cell${styleAttr}${mergeAttr}><Data ss:Type="String">${escXml(value ?? '')}</Data></Cell>`;
}

function emptyCell(style?: Style) {
  const styleAttr = style ? ` ss:StyleID="${style}"` : '';
  return `<Cell${styleAttr}><Data ss:Type="String"></Data></Cell>`;
}

function row(cells: string, height?: number) {
  const h = height != null ? ` ss:Height="${height}"` : '';
  return `<Row${h}>${cells}</Row>`;
}

function blankRow(cols = 2) {
  return row(Array.from({ length: cols }, () => emptyCell()).join(''));
}

function col(width: number) {
  return `<Column ss:AutoFitWidth="0" ss:Width="${width}"/>`;
}

function sheet(name: string, columns: string, rowsXml: string) {
  return `<Worksheet ss:Name="${escXml(name)}"><Table>${columns}${rowsXml}</Table>
  <WorksheetOptions xmlns="urn:schemas-microsoft-com:office:excel">
   <PageSetup>
    <Layout x:Orientation="Portrait"/>
    <Header x:Margin="0.3"/>
    <Footer x:Margin="0.3"/>
    <PageMargins x:Bottom="0.5" x:Left="0.5" x:Right="0.5" x:Top="0.5"/>
   </PageSetup>
   <FitToPage/>
   <Print>
    <ValidPrinterInfo/>
    <PaperSizeIndex>9</PaperSizeIndex>
    <FitWidth>1</FitWidth>
    <FitHeight>0</FitHeight>
   </Print>
  </WorksheetOptions>
</Worksheet>`;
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

const BORDER = `
    <Border ss:Position="Left" ss:LineStyle="Continuous" ss:Weight="1" ss:Color="#CBD5E1"/>
    <Border ss:Position="Right" ss:LineStyle="Continuous" ss:Weight="1" ss:Color="#CBD5E1"/>
    <Border ss:Position="Top" ss:LineStyle="Continuous" ss:Weight="1" ss:Color="#CBD5E1"/>
    <Border ss:Position="Bottom" ss:LineStyle="Continuous" ss:Weight="1" ss:Color="#CBD5E1"/>`;

const STYLES = `
 <Styles>
  <Style ss:ID="Default" ss:Name="Normal">
   <Alignment ss:Vertical="Center"/>
   <Font ss:FontName="Calibri" ss:Size="11" ss:Color="#0F172A"/>
  </Style>
  <Style ss:ID="title">
   <Font ss:FontName="Calibri" ss:Size="18" ss:Bold="1" ss:Color="#0F766E"/>
   <Alignment ss:Horizontal="Left" ss:Vertical="Center"/>
  </Style>
  <Style ss:ID="subtitle">
   <Font ss:FontName="Calibri" ss:Size="11" ss:Color="#475569"/>
   <Alignment ss:Vertical="Center"/>
  </Style>
  <Style ss:ID="section">
   <Font ss:FontName="Calibri" ss:Size="11" ss:Bold="1" ss:Color="#134E4A"/>
   <Interior ss:Color="#CCFBF1" ss:Pattern="Solid"/>
   <Alignment ss:Vertical="Center"/>
  </Style>
  <Style ss:ID="header">
   <Font ss:FontName="Calibri" ss:Size="11" ss:Bold="1" ss:Color="#FFFFFF"/>
   <Interior ss:Color="#0F766E" ss:Pattern="Solid"/>
   <Alignment ss:Horizontal="Center" ss:Vertical="Center" ss:WrapText="1"/>
   <Borders>${BORDER}</Borders>
  </Style>
  <Style ss:ID="label">
   <Font ss:FontName="Calibri" ss:Size="11"/>
   <Alignment ss:Vertical="Center"/>
   <Borders>${BORDER}</Borders>
  </Style>
  <Style ss:ID="text">
   <Font ss:FontName="Calibri" ss:Size="11"/>
   <Alignment ss:Vertical="Center"/>
   <Borders>${BORDER}</Borders>
  </Style>
  <Style ss:ID="textAlt">
   <Font ss:FontName="Calibri" ss:Size="11"/>
   <Interior ss:Color="#F8FAFC" ss:Pattern="Solid"/>
   <Alignment ss:Vertical="Center"/>
   <Borders>${BORDER}</Borders>
  </Style>
  <Style ss:ID="muted">
   <Font ss:FontName="Calibri" ss:Size="10" ss:Color="#64748B"/>
   <Alignment ss:Vertical="Center"/>
  </Style>
  <Style ss:ID="note">
   <Font ss:FontName="Calibri" ss:Size="9" ss:Color="#64748B" ss:Italic="1"/>
   <Alignment ss:Vertical="Center" ss:WrapText="1"/>
  </Style>
  <Style ss:ID="money">
   <Font ss:FontName="Calibri" ss:Size="11"/>
   <NumberFormat ss:Format="#,##0"/>
   <Alignment ss:Horizontal="Right" ss:Vertical="Center"/>
   <Borders>${BORDER}</Borders>
  </Style>
  <Style ss:ID="moneyAlt">
   <Font ss:FontName="Calibri" ss:Size="11"/>
   <NumberFormat ss:Format="#,##0"/>
   <Interior ss:Color="#F8FAFC" ss:Pattern="Solid"/>
   <Alignment ss:Horizontal="Right" ss:Vertical="Center"/>
   <Borders>${BORDER}</Borders>
  </Style>
  <Style ss:ID="moneyBold">
   <Font ss:FontName="Calibri" ss:Size="11" ss:Bold="1"/>
   <NumberFormat ss:Format="#,##0"/>
   <Alignment ss:Horizontal="Right" ss:Vertical="Center"/>
   <Borders>${BORDER}</Borders>
  </Style>
  <Style ss:ID="int">
   <Font ss:FontName="Calibri" ss:Size="11"/>
   <NumberFormat ss:Format="#,##0"/>
   <Alignment ss:Horizontal="Right" ss:Vertical="Center"/>
   <Borders>${BORDER}</Borders>
  </Style>
  <Style ss:ID="intAlt">
   <Font ss:FontName="Calibri" ss:Size="11"/>
   <NumberFormat ss:Format="#,##0"/>
   <Interior ss:Color="#F8FAFC" ss:Pattern="Solid"/>
   <Alignment ss:Horizontal="Right" ss:Vertical="Center"/>
   <Borders>${BORDER}</Borders>
  </Style>
  <Style ss:ID="totalLabel">
   <Font ss:FontName="Calibri" ss:Size="11" ss:Bold="1"/>
   <Interior ss:Color="#ECFDF5" ss:Pattern="Solid"/>
   <Alignment ss:Vertical="Center"/>
   <Borders>${BORDER}</Borders>
  </Style>
  <Style ss:ID="totalMoney">
   <Font ss:FontName="Calibri" ss:Size="11" ss:Bold="1"/>
   <NumberFormat ss:Format="#,##0"/>
   <Interior ss:Color="#ECFDF5" ss:Pattern="Solid"/>
   <Alignment ss:Horizontal="Right" ss:Vertical="Center"/>
   <Borders>${BORDER}</Borders>
  </Style>
 </Styles>`;

function kpiRow(label: string, value: number, emphasize = false) {
  return row(cell(label, 'label') + cell(value, emphasize ? 'moneyBold' : 'money', 'Number'), 20);
}

function alt(i: number) {
  return i % 2 === 1;
}

/** Xuất báo cáo SpreadsheetML (.xls) — mở Excel, có style/header/định dạng tiền. */
export function downloadSalesReportExcel(report: SalesReport) {
  const seriesTitle = report.groupBy === 'month' ? 'Theo tháng' : 'Theo ngày';
  const periodCol = report.groupBy === 'month' ? 'Tháng' : 'Ngày';
  const range = `${fmtDate(report.fromDate)} → ${fmtDate(report.toDate)}`;

  const overview = [
    row(cell('BÁO CÁO BÁN HÀNG', 'title', 'String', 1), 28),
    row(cell('Hải sản Hòa Bình', 'subtitle', 'String', 1), 18),
    blankRow(),
    row(cell('Thông tin kỳ', 'section', 'String', 1), 22),
    row(cell('Kỳ báo cáo', 'label') + cell(report.label, 'text'), 20),
    row(cell('Từ ngày', 'label') + cell(fmtDate(report.fromDate), 'text'), 20),
    row(cell('Đến ngày', 'label') + cell(fmtDate(report.toDate), 'text'), 20),
    blankRow(),
    row(cell('Chỉ tiêu kỳ này', 'section', 'String', 1), 22),
    row(cell('Chỉ tiêu', 'header') + cell('Giá trị (₫)', 'header'), 24),
    kpiRow('Doanh thu', report.revenue, true),
    ...(report.retainedFromVoided > 0
      ? [
          kpiRow('  Từ đơn hoàn tất', Math.max(0, report.revenue - report.retainedFromVoided)),
          kpiRow(
            `  Khách mất cọc / không hoàn (${report.voidedBreakdown.forfeitCount} đơn)`,
            report.voidedBreakdown.forfeitAmount,
          ),
          kpiRow(
            `  Hoàn một phần — phần giữ lại (${report.voidedBreakdown.partialRefundCount} đơn)`,
            report.voidedBreakdown.partialRefundAmount,
          ),
          kpiRow('  Tổng đã thu từ đơn hủy', report.voidedBreakdown.collected),
        ]
      : []),
    kpiRow('Vốn hàng', report.cogs),
    kpiRow('Lợi nhuận gộp', report.profit, true),
    kpiRow('Chi phí sản xuất', report.overhead),
    kpiRow('Lợi nhuận ròng', report.netProfit, true),
    kpiRow('Số đơn', report.orderCount),
    kpiRow('Giá trị đơn trung bình', report.avgOrder),
    blankRow(),
    row(
      cell(
        'Lợi nhuận ròng = lợi nhuận gộp − chi phí SX kỳ (điện/nước/gas). Số tiền làm tròn đến đồng.',
        'note',
        'String',
        1,
      ),
      32,
    ),
  ].join('');

  const seriesRows = [
    row(cell(`Doanh thu ${seriesTitle.toLowerCase()}`, 'title', 'String', 3), 26),
    row(cell(`Kỳ: ${report.label} · ${range}`, 'subtitle', 'String', 3), 18),
    blankRow(4),
    row(
      cell(periodCol, 'header') +
        cell('Doanh thu (₫)', 'header') +
        cell('Số đơn', 'header') +
        cell('Lợi nhuận gộp (₫)', 'header'),
      24,
    ),
    ...report.series.map((p, i) => {
      const odd = alt(i);
      return row(
        cell(fmtPeriod(p.date, report.groupBy), odd ? 'textAlt' : 'text') +
          cell(p.revenue, odd ? 'moneyAlt' : 'money', 'Number') +
          cell(p.orders, odd ? 'intAlt' : 'int', 'Number') +
          cell(p.profit ?? 0, odd ? 'moneyAlt' : 'money', 'Number'),
        20,
      );
    }),
    row(
      cell('Tổng', 'totalLabel') +
        cell(
          report.series.reduce((s, p) => s + p.revenue, 0),
          'totalMoney',
          'Number',
        ) +
        cell(
          report.series.reduce((s, p) => s + p.orders, 0),
          'totalMoney',
          'Number',
        ) +
        cell(
          report.series.reduce((s, p) => s + (p.profit ?? 0), 0),
          'totalMoney',
          'Number',
        ),
      22,
    ),
  ].join('');

  const productRows = [
    row(cell('Top sản phẩm theo doanh thu', 'title', 'String', 2), 26),
    row(cell(`Kỳ: ${range}`, 'subtitle', 'String', 2), 18),
    blankRow(3),
    row(cell('#', 'header') + cell('Sản phẩm', 'header') + cell('Doanh thu (₫)', 'header'), 24),
    ...(report.topProducts.length
      ? report.topProducts.map((r, i) => {
          const odd = alt(i);
          return row(
            cell(i + 1, odd ? 'intAlt' : 'int', 'Number') +
              cell(r.label, odd ? 'textAlt' : 'text') +
              cell(r.value, odd ? 'moneyAlt' : 'money', 'Number'),
            20,
          );
        })
      : [row(cell('', 'muted') + cell('Không có dữ liệu trong kỳ', 'muted') + emptyCell('muted'))]),
  ].join('');

  const customerRows = [
    row(cell('Top khách hàng theo doanh thu', 'title', 'String', 2), 26),
    row(cell(`Kỳ: ${range}`, 'subtitle', 'String', 2), 18),
    blankRow(3),
    row(cell('#', 'header') + cell('Khách hàng', 'header') + cell('Doanh thu (₫)', 'header'), 24),
    ...(report.topCustomers.length
      ? report.topCustomers.map((r, i) => {
          const odd = alt(i);
          return row(
            cell(i + 1, odd ? 'intAlt' : 'int', 'Number') +
              cell(r.label, odd ? 'textAlt' : 'text') +
              cell(r.value, odd ? 'moneyAlt' : 'money', 'Number'),
            20,
          );
        })
      : [row(cell('', 'muted') + cell('Không có dữ liệu trong kỳ', 'muted') + emptyCell('muted'))]),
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
  <Author>Hai san Hoa Binh</Author>
 </DocumentProperties>
${STYLES}
${sheet('Tong quan', col(200) + col(180), overview)}
${sheet(
  report.groupBy === 'month' ? 'Theo thang' : 'Theo ngay',
  col(110) + col(130) + col(80) + col(130),
  seriesRows,
)}
${sheet('Theo san pham', col(36) + col(300) + col(130), productRows)}
${sheet('Theo khach hang', col(36) + col(300) + col(130), customerRows)}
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

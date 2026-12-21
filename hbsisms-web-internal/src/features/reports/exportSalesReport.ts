import type { SalesReport, YearlyReport, YearMonthPoint } from './types';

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
  | 'note'
  | 'pct'
  | 'pctAlt'
  | 'totalPct';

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
  <Style ss:ID="pct">
   <Font ss:FontName="Calibri" ss:Size="11"/>
   <NumberFormat ss:Format="+0.0%;-0.0%;0.0%"/>
   <Alignment ss:Horizontal="Right" ss:Vertical="Center"/>
   <Borders>${BORDER}</Borders>
  </Style>
  <Style ss:ID="pctAlt">
   <Font ss:FontName="Calibri" ss:Size="11"/>
   <NumberFormat ss:Format="+0.0%;-0.0%;0.0%"/>
   <Interior ss:Color="#F8FAFC" ss:Pattern="Solid"/>
   <Alignment ss:Horizontal="Right" ss:Vertical="Center"/>
   <Borders>${BORDER}</Borders>
  </Style>
  <Style ss:ID="totalPct">
   <Font ss:FontName="Calibri" ss:Size="11" ss:Bold="1"/>
   <NumberFormat ss:Format="+0.0%;-0.0%;0.0%"/>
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

  const stamp = `${report.fromDate.replace(/-/g, '')}-${report.toDate.replace(/-/g, '')}`;
  downloadXml(xml, `bao-cao-ban-hang-${stamp}.xls`);
}

function downloadXml(xml: string, filename: string) {
  const blob = new Blob([`\uFEFF${xml}`], { type: 'application/vnd.ms-excel;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  a.click();
  URL.revokeObjectURL(url);
}

/** Tỉ lệ thay đổi (0.125 = +12,5%); null khi kỳ gốc chưa có số liệu. */
function changeRatio(current: number, base: number | null | undefined): number | null {
  if (base == null || base <= 0) return null;
  return (current - base) / base;
}

/** Ô phần trăm — không làm tròn về số nguyên như cell(); "—" khi không so được. */
function pctCell(ratio: number | null, style: 'pct' | 'pctAlt' | 'totalPct') {
  if (ratio == null || !Number.isFinite(ratio)) {
    const textStyle: Style = style === 'totalPct' ? 'totalLabel' : style === 'pctAlt' ? 'textAlt' : 'text';
    return cell('—', textStyle);
  }
  return `<Cell ss:StyleID="${style}"><Data ss:Type="Number">${Math.round(ratio * 10000) / 10000}</Data></Cell>`;
}

function cycleLabel(p: YearMonthPoint) {
  return `${fmtDate(p.fromDate).slice(0, 5)} → ${fmtDate(p.toDate).slice(0, 5)}`;
}

/** Xuất báo cáo năm: tổng quan so cùng kỳ, 12 tháng năm đang xem, 12 tháng năm trước. */
export function downloadYearlyReportExcel(report: YearlyReport) {
  const { year, months, previousMonths, total, previousTotal, elapsedMonths } = report;
  const prevYear = year - 1;
  const partial = elapsedMonths > 0 && elapsedMonths < 12;
  const compareLabel = partial ? `${elapsedMonths} tháng đầu năm ${prevYear}` : `Năm ${prevYear}`;

  const growth = (pct: number | null) => (pct == null ? null : pct / 100);
  const kpi = (label: string, cur: number, prev: number, ratio: number | null, emphasize = false) =>
    row(
      cell(label, 'label') +
        cell(cur, emphasize ? 'moneyBold' : 'money', 'Number') +
        cell(prev, 'money', 'Number') +
        pctCell(ratio, 'pct'),
      20,
    );

  const overview = [
    row(cell(`BÁO CÁO NĂM ${year}`, 'title', 'String', 3), 28),
    row(cell('Hải sản Hòa Bình', 'subtitle', 'String', 3), 18),
    blankRow(4),
    row(cell('Thông tin kỳ', 'section', 'String', 3), 22),
    row(cell('Năm báo cáo', 'label') + cell(String(year), 'text', 'String', 2), 20),
    row(cell('Từ ngày', 'label') + cell(fmtDate(report.fromDate), 'text', 'String', 2), 20),
    row(cell('Đến ngày', 'label') + cell(fmtDate(report.toDate), 'text', 'String', 2), 20),
    row(cell('Cách chia tháng', 'label') + cell('Chu kỳ 25 → 24 (tháng 1 bắt đầu 25/12 năm trước)', 'text', 'String', 2), 20),
    row(cell('Số tháng đã qua', 'label') + cell(`${elapsedMonths}/12`, 'text', 'String', 2), 20),
    blankRow(4),
    row(cell('So sánh cùng kỳ', 'section', 'String', 3), 22),
    row(
      cell('Chỉ tiêu', 'header') +
        cell(partial ? `${elapsedMonths} tháng đầu ${year}` : `Năm ${year}`, 'header') +
        cell(compareLabel, 'header') +
        cell('Thay đổi', 'header'),
      30,
    ),
    kpi('Doanh thu (₫)', total.revenue, previousTotal.revenue, growth(report.revenueGrowthPct), true),
    kpi(
      '  Trong đó: giữ lại từ đơn hủy (₫)',
      total.retainedFromVoided,
      previousTotal.retainedFromVoided,
      changeRatio(total.retainedFromVoided, previousTotal.retainedFromVoided),
    ),
    kpi('Vốn hàng (₫)', total.cogs, previousTotal.cogs, changeRatio(total.cogs, previousTotal.cogs)),
    kpi('Lợi nhuận gộp (₫)', total.profit, previousTotal.profit, growth(report.profitGrowthPct), true),
    kpi('Chi phí sản xuất (₫)', total.overhead, previousTotal.overhead, changeRatio(total.overhead, previousTotal.overhead)),
    kpi('Lợi nhuận ròng (₫)', total.netProfit, previousTotal.netProfit, growth(report.netProfitGrowthPct), true),
    kpi('Số đơn hoàn tất', total.orderCount, previousTotal.orderCount, growth(report.orderCountGrowthPct)),
    blankRow(4),
    row(
      cell(
        `"—" = năm ${prevYear} chưa có số liệu để so. Lợi nhuận ròng = lợi nhuận gộp − chi phí SX − chi phí giao hàng thực tế. Số tiền làm tròn đến đồng.`,
        'note',
        'String',
        3,
      ),
      36,
    ),
  ].join('');

  const monthHeader = (withCompare: boolean) =>
    row(
      cell('Tháng', 'header') +
        cell('Kỳ', 'header') +
        cell('Doanh thu (₫)', 'header') +
        (withCompare
          ? cell('So tháng trước', 'header') + cell(`Cùng tháng ${prevYear} (₫)`, 'header') + cell('So năm trước', 'header')
          : '') +
        cell('Vốn hàng (₫)', 'header') +
        cell('Lợi nhuận gộp (₫)', 'header') +
        cell('Chi phí SX (₫)', 'header') +
        cell('Lợi nhuận ròng (₫)', 'header') +
        cell('Số đơn', 'header') +
        cell('Giữ lại từ đơn hủy (₫)', 'header'),
      32,
    );

  const monthRow = (p: YearMonthPoint, i: number, list: YearMonthPoint[], prevList: YearMonthPoint[] | null) => {
    const odd = alt(i);
    const money = odd ? 'moneyAlt' : 'money';
    const int = odd ? 'intAlt' : 'int';
    const text = odd ? 'textAlt' : 'text';
    const pct = odd ? 'pctAlt' : 'pct';
    const label = `Tháng ${p.month}/${year - (prevList ? 0 : 1)}`;
    if (p.future) {
      const mergeAcross = prevList ? 9 : 6;
      return row(cell(label, text) + cell(cycleLabel(p), text) + cell('Chưa tới kỳ', text, 'String', mergeAcross), 20);
    }
    let compare = '';
    if (prevList) {
      const before = i === 0 ? prevList[11] : list[i - 1];
      const same = prevList[i];
      compare =
        pctCell(changeRatio(p.revenue, before?.revenue), pct) +
        (same && same.revenue > 0 ? cell(same.revenue, money, 'Number') : cell('—', text)) +
        pctCell(changeRatio(p.revenue, same?.revenue), pct);
    }
    return row(
      cell(label, text) +
        cell(cycleLabel(p), text) +
        cell(p.revenue, money, 'Number') +
        compare +
        cell(p.cogs, money, 'Number') +
        cell(p.profit, money, 'Number') +
        cell(p.overhead, money, 'Number') +
        cell(p.netProfit, money, 'Number') +
        cell(p.orderCount, int, 'Number') +
        cell(p.retainedFromVoided, money, 'Number'),
      20,
    );
  };

  const totalRow = (label: string, t: YearMonthPoint, withCompare: boolean) =>
    row(
      cell(label, 'totalLabel') +
        cell(withCompare && partial ? `${elapsedMonths} tháng` : '12 tháng', 'totalLabel') +
        cell(t.revenue, 'totalMoney', 'Number') +
        (withCompare
          ? cell('', 'totalLabel') +
            (previousTotal.revenue > 0 ? cell(previousTotal.revenue, 'totalMoney', 'Number') : cell('—', 'totalLabel')) +
            pctCell(growth(report.revenueGrowthPct), 'totalPct')
          : '') +
        cell(t.cogs, 'totalMoney', 'Number') +
        cell(t.profit, 'totalMoney', 'Number') +
        cell(t.overhead, 'totalMoney', 'Number') +
        cell(t.netProfit, 'totalMoney', 'Number') +
        cell(t.orderCount, 'totalMoney', 'Number') +
        cell(t.retainedFromVoided, 'totalMoney', 'Number'),
      22,
    );

  const sumAll = (list: YearMonthPoint[]): YearMonthPoint =>
    list.reduce(
      (s, p) => ({
        ...s,
        revenue: s.revenue + p.revenue,
        cogs: s.cogs + p.cogs,
        profit: s.profit + p.profit,
        overhead: s.overhead + p.overhead,
        netProfit: s.netProfit + p.netProfit,
        orderCount: s.orderCount + p.orderCount,
        retainedFromVoided: s.retainedFromVoided + p.retainedFromVoided,
      }),
      { ...total, revenue: 0, cogs: 0, profit: 0, overhead: 0, netProfit: 0, orderCount: 0, retainedFromVoided: 0 },
    );

  const currentRows = [
    row(cell(`Doanh thu theo tháng — năm ${year}`, 'title', 'String', 11), 26),
    row(cell(`Chu kỳ 25 → 24 · so với tháng trước và cùng tháng năm ${prevYear}`, 'subtitle', 'String', 11), 18),
    blankRow(12),
    monthHeader(true),
    ...months.map((p, i) => monthRow(p, i, months, previousMonths)),
    totalRow(partial ? `Tổng ${elapsedMonths} tháng` : `Tổng năm ${year}`, total, true),
  ].join('');

  const previousRows = [
    row(cell(`Doanh thu theo tháng — năm ${prevYear}`, 'title', 'String', 8), 26),
    row(cell('Số liệu năm trước để đối chiếu', 'subtitle', 'String', 8), 18),
    blankRow(9),
    monthHeader(false),
    ...previousMonths.map((p, i) => monthRow(p, i, previousMonths, null)),
    totalRow(`Tổng năm ${prevYear}`, sumAll(previousMonths), false),
  ].join('');

  const monthCols = (withCompare: boolean) =>
    col(90) +
    col(100) +
    col(120) +
    (withCompare ? col(95) + col(130) + col(95) : '') +
    col(120) +
    col(120) +
    col(110) +
    col(120) +
    col(70) +
    col(130);

  const xml = `<?xml version="1.0" encoding="UTF-8"?>
<?mso-application progid="Excel.Sheet"?>
<Workbook xmlns="urn:schemas-microsoft-com:office:spreadsheet"
 xmlns:o="urn:schemas-microsoft-com:office:office"
 xmlns:x="urn:schemas-microsoft-com:office:excel"
 xmlns:ss="urn:schemas-microsoft-com:office:spreadsheet"
 xmlns:html="http://www.w3.org/TR/REC-html40">
 <DocumentProperties xmlns="urn:schemas-microsoft-com:office:office">
  <Title>Bao cao nam ${year}</Title>
  <Author>Hai san Hoa Binh</Author>
 </DocumentProperties>
${STYLES}
${sheet('Tong quan', col(230) + col(150) + col(170) + col(90), overview)}
${sheet(`Theo thang ${year}`, monthCols(true), currentRows)}
${sheet(`Nam ${prevYear}`, monthCols(false), previousRows)}
</Workbook>`;

  downloadXml(xml, `bao-cao-nam-${year}.xls`);
}

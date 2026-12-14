import fs from 'fs';
import pg from 'pg';

const env = Object.fromEntries(
  fs
    .readFileSync('.env', 'utf8')
    .split(/\r?\n/)
    .filter((l) => l && !l.startsWith('#') && l.includes('='))
    .map((l) => {
      const i = l.indexOf('=');
      return [l.slice(0, i), l.slice(i + 1)];
    }),
);

const jdbc = env.DB_URL || '';
let pgUrl = jdbc.startsWith('jdbc:')
  ? jdbc.replace(/^jdbc:/, '').replace(/([?&])prepareThreshold=\d+&?/, '$1').replace(/[?&]$/, '')
  : jdbc;
const u = encodeURIComponent(env.DB_USERNAME || '');
const p = encodeURIComponent(env.DB_PASSWORD || '');
pgUrl = pgUrl.replace(/^postgresql:\/\//, `postgresql://${u}:${p}@`);
const client = new pg.Client({
  connectionString: pgUrl,
  ssl: { rejectUnauthorized: false },
});

await client.connect();

const negSql = `
  select count(*)::int as n
  from hbsisms.sales_order_line l
  join hbsisms.sales_order o on o.id = l.order_id
  where o.state = 'COMPLETED'
    and l.qty_khay > 0 and l.line_total > 0
    and coalesce(l.final_unit_cost, l.unit_cost, 0) * l.qty_khay > l.line_total
`;

const before = await client.query(negSql);
console.log('negative_lines_before', before.rows[0].n);

const upd = await client.query(`
  update hbsisms.sales_order_line l
  set
    unit_cost = least(
      coalesce(l.unit_cost, round((l.line_total / l.qty_khay) * 0.70, 2)),
      round((l.line_total / l.qty_khay) * 0.70, 2)
    ),
    final_unit_cost = case
      when l.final_unit_cost is null then null
      else least(l.final_unit_cost, round((l.line_total / l.qty_khay) * 0.70, 2))
    end
  from hbsisms.sales_order o
  where o.id = l.order_id
    and o.state = 'COMPLETED'
    and l.qty_khay > 0 and l.line_total > 0
    and coalesce(l.final_unit_cost, l.unit_cost, 0) * l.qty_khay > l.line_total
`);
console.log('lines_updated', upd.rowCount);

const after = await client.query(negSql);
console.log('negative_lines_after', after.rows[0].n);

const sample = await client.query(`
  select o.code,
    round(sum(l.line_total - coalesce(l.final_unit_cost, l.unit_cost, 0) * l.qty_khay), 2) as gross
  from hbsisms.sales_order o
  join hbsisms.sales_order_line l on l.order_id = o.id
  where o.code in ('SO-2026-0409','SO-2026-0404','SO-2026-0464')
  group by o.code
  order by o.code
`);
console.log('sample', sample.rows);

// Bump list prices that sit below latest finished tray unit_cost so future orders aren't under cost.
const priceUpd = await client.query(`
  with latest_lot as (
    select distinct on (l.variant_id)
      l.variant_id,
      coalesce(l.unit_cost_final, l.unit_cost) as tray_cost
    from hbsisms.lot l
    where coalesce(l.unit_cost_final, l.unit_cost) is not null
      and coalesce(l.unit_cost_final, l.unit_cost) > 0
    order by l.variant_id, l.id desc
  )
  update hbsisms.product_variant v
  set list_price = round(ll.tray_cost * 1.30 / 1000.0) * 1000
  from latest_lot ll
  where v.id = ll.variant_id
    and v.is_active = true
    and coalesce(v.list_price, 0) < ll.tray_cost
  returning v.sku, v.list_price
`);
console.log('list_prices_raised', priceUpd.rowCount, priceUpd.rows.slice(0, 8));

await client.end();

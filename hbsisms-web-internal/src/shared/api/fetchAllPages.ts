import type { Page } from './client';

/** Cỡ trang lớn nhất API cho phép. */
const MAX_PAGE_SIZE = 100;

/** Lấy hết các trang của một danh sách ngắn (vd. việc chờ duyệt) để gộp và sắp xếp ở giao diện. */
export async function fetchAllPages<T>(load: (page: number, pageSize: number) => Promise<Page<T>>): Promise<T[]> {
  const items: T[] = [];
  for (let page = 1; ; page += 1) {
    const res = await load(page, MAX_PAGE_SIZE);
    items.push(...res.items);
    if (res.items.length === 0 || items.length >= res.total) return items;
  }
}

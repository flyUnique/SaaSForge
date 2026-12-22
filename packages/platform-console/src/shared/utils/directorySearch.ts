/** Match separate words against explicitly selected display fields only. */
export function directoryFilter<T>(
  items: T[], keyword: string, fields: (item: T) => (string | null | undefined)[]
): T[] {
  const words = keyword.toLowerCase().trim().split(/\s+/).filter(Boolean);
  if (!words.length) return items;
  return items.filter(item => {
    const text = fields(item).join(' ').toLowerCase();
    return words.every(word => text.includes(word));
  });
}

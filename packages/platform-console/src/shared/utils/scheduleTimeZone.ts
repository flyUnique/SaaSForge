/** Resolve a region or a Java ZoneId fixed offset without using the browser's local zone. */
export function scheduleTimeZone(value: string) {
  const zone = value.trim();
  if (!zone) return;
  if (zone === 'Z' || zone === 'UT') return { timeZone: 'UTC', offsetSeconds: 0 };
  const offset = /^(?:UTC|UT|GMT)?([+-])(\d{1,2})(?:(:?)(\d{2})(?:\3(\d{2}))?)?$/.exec(zone);
  if (offset) {
    const [, sign, hour, , minute = '0', second = '0'] = offset;
    if ((offset[4] && hour.length !== 2) || +minute > 59 || +second > 59) return;
    const seconds = +hour * 3600 + +minute * 60 + +second;
    if (seconds > 18 * 3600) return;
    return { timeZone: 'UTC', offsetSeconds: sign === '-' ? -seconds : seconds };
  }
  try {
    // Intl accepts incorrect case for region names. ZoneId requires the exact spelling.
    const canonical = new Intl.DateTimeFormat('en', { timeZone: zone }).resolvedOptions().timeZone;
    if (canonical.toLowerCase() === zone.toLowerCase() && canonical !== zone) return;
    return { timeZone: zone, offsetSeconds: 0 };
  } catch {
    return;
  }
}

export const scheduleTimeZoneRules = [
  { required: true, whitespace: true, message: '请输入时区' },
  { validator: async (_: unknown, value?: string) => {
    if (value?.trim() && !scheduleTimeZone(value)) throw new Error('请输入有效时区，如 Asia/Shanghai 或 UTC+08:00');
  } }
];

export function formatHkd(amount: number) {
  return new Intl.NumberFormat('zh-HK', {
    style: 'currency',
    currency: 'HKD',
    currencyDisplay: 'code'
  }).format(amount);
}

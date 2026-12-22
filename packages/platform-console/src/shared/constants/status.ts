export const orderStatusLabels = {
  pendingPayment: '待支付',
  paymentReviewing: '回单待确认',
  paid: '已付款',
  inService: '服务中',
  completed: '已完成',
  cancelled: '已取消'
} as const;

export const executionScopeLabels = {
  APP: '应用执行',
  PLATFORM: '平台执行'
} as const;

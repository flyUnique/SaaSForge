export function capacityLabel(value: string) {
  return ({
    OPERATOR: '经办人',
    LEGAL_REPRESENTATIVE: '法定代表人',
    AUTHORIZED_REPRESENTATIVE: '授权代表'
  }[value] ?? value);
}

import type { ThemeConfig } from 'antd';

export const workflowCozeTheme: ThemeConfig = {
  token: {
    colorPrimary: '#5147ff',
    colorText: 'rgba(15, 21, 40, 0.82)',
    colorTextSecondary: '#64646d',
    colorBgContainer: '#fcfcff',
    borderRadius: 6,
    fontSize: 12,
    controlHeight: 32
  },
  components: { Select: { optionFontSize: 12 } }
};

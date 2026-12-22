import type { ThemeConfig } from 'antd';

export const platformTheme: ThemeConfig = {
  token: {
    colorPrimary: '#87620a',
    colorPrimaryHover: '#785604',
    colorError: '#b32424',
    colorErrorHover: '#981e1e',
    colorErrorActive: '#801919',
    colorLink: '#0958b5',
    colorLinkHover: '#004794',
    colorLinkActive: '#003975',
    fontSize: 14,
    controlHeight: 32,
    colorTextSecondary: '#646b76',
    colorTextDescription: '#646b76',
    colorTextPlaceholder: '#6b6b6b',
    colorBgLayout: '#f5f5f5',
    colorBgContainer: '#ffffff',
    borderRadius: 6,
    fontFamily:
      "-apple-system, BlinkMacSystemFont, 'Segoe UI', 'PingFang SC', 'Microsoft YaHei', sans-serif"
  },
  components: {
    Descriptions: { labelColor: '#525d6e' },
    List: { colorTextDisabled: '#646b76' },
    Select: { colorTextDisabled: '#515966', multipleItemColorDisabled: '#515966' },
    Steps: { colorTextQuaternary: '#646b76' },
    Switch: { colorTextQuaternary: '#646b76', colorTextTertiary: '#515966' },
    Table: { colorTextDisabled: '#646b76', rowSelectedBg: '#fff8e6', rowSelectedHoverBg: '#fff2cf' },
    Tag: {
      colorSuccess: '#216b22', colorInfo: '#0958b5', colorError: '#b32424', colorWarning: '#805000',
      green7: '#216b22', blue7: '#0958b5', orange7: '#8c4600', volcano7: '#ac340f', gold7: '#805000', red7: '#b32424'
    },
    Typography: { fontSizeHeading2: 22, fontSizeHeading3: 22, fontSizeHeading4: 16 },
    Layout: {
      bodyBg: '#f5f5f5',
      headerBg: '#ffffff',
      siderBg: '#ffffff'
    },
    Menu: {
      itemSelectedBg: '#f6eedb',
      itemSelectedColor: '#87620a',
      itemHeight: 40,
      itemMarginInline: 8,
      itemBorderRadius: 6
    }
  }
};

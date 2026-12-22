import type { Locator, Page } from '@playwright/test';

export function tabThroughControls(target: Page | Locator, backwards = false) {
  // On macOS, WebKit's default Tab order skips buttons. Option+Tab includes them.
  const page = 'keyboard' in target ? target : target.page();
  const option = process.platform === 'darwin' && page.context().browser()?.browserType().name() === 'webkit';
  const key = (option ? 'Alt+' : '') + (backwards ? 'Shift+Tab' : 'Tab');
  return 'keyboard' in target ? target.keyboard.press(key) : target.press(key);
}

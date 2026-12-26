// Render the BotMonkey icons from assets/*.svg in headless Chrome:
//   assets/icon.png (256 px, app + installer), assets/tray.png + @1.5x + @2x (16/24/32 px, plain mark).
const { chromium } = require('playwright-core');
const fs = require('fs');
const path = require('path');
const A = path.join(__dirname, '..', 'assets');
(async () => {
  const browser = await chromium.launch({ executablePath: '/usr/bin/google-chrome', args: ['--no-sandbox'] });
  const page = await browser.newPage();
  const render = async (svg, px, out) => {
    const data = fs.readFileSync(path.join(A, svg), 'utf8');
    await page.setViewportSize({ width: px, height: px });
    await page.setContent(`<html><body style="margin:0;background:transparent">${data.replace('<svg ', `<svg width="${px}" height="${px}" `)}</body></html>`);
    await page.screenshot({ path: path.join(A, out), omitBackground: true, clip: { x: 0, y: 0, width: px, height: px } });
  };
  await render('monkeybot.svg', 256, 'icon.png');
  await render('monkeybot-plain.svg', 16, 'tray.png');
  await render('monkeybot-plain.svg', 24, 'tray@1.5x.png');
  await render('monkeybot-plain.svg', 32, 'tray@2x.png');
  await browser.close();
  console.log('icons written to assets/');
})();

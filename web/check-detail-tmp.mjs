import { chromium } from '@playwright/test'
const browser = await chromium.launch({ headless: true })
const context = await browser.newContext({ viewport: { width: 1440, height: 1000 } })
const page = await context.newPage()
const apis = []
page.on('response', r => { if (r.url().includes('/positions/')) apis.push([r.status(), r.url()]) })
await page.goto('http://localhost:5173/finance/accounts/investment/detail?positionId=86', { waitUntil: 'networkidle', timeout: 30000 })
await page.waitForTimeout(2000)
console.log('URL:', page.url())
console.log('APIS:', JSON.stringify(apis))
console.log('BODY:', (await page.locator('body').innerText()).slice(0, 2500))
await browser.close()

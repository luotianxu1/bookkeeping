import { expect, test } from 'vitest'
import type { InvestmentPosition } from '@/api/modules/finance'
import {
  getHoldingActionValue,
  getHoldingDayProfitText,
  isFundQuoteStale,
} from '@/pages/finance/InvestmentAccountPage/holdingDisplay'

const position = (overrides: Partial<InvestmentPosition> = {}): InvestmentPosition => ({
  productType: 'fund',
  quoteDate: '2026-12-01',
  dayProfit: 31.65,
  holdingQuantity: 100,
  marketValue: 1000,
  costAmount: 900,
  subscriptionStatus: 'confirmed',
  ...overrides,
} as InvestmentPosition)

test('QDII 昨日净值但后端标记已跟上结算节奏时不显示待更新', () => {
  const item = position({ quoteDate: '2026-12-01', quoteUpToDate: true })
  expect(isFundQuoteStale(item)).toBe(false)
  expect(getHoldingDayProfitText(item)).toBe('¥31.65')
  expect(getHoldingActionValue(item)).toBe('¥31.65')
})

test('后端标记净值未跟上时显示待更新，即使 quoteDate 是今天', () => {
  const item = position({ quoteDate: '2026-12-02', quoteUpToDate: false })
  expect(isFundQuoteStale(item)).toBe(true)
  expect(getHoldingDayProfitText(item)).toBe('待更新')
})

test('quoteUpToDate 缺失时回退本地净值日期比对', () => {
  const now = new Date()
  const today = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`
  expect(isFundQuoteStale(position({ quoteDate: today, quoteUpToDate: null }))).toBe(false)
  expect(isFundQuoteStale(position({ quoteDate: '2026-12-01', quoteUpToDate: null }))).toBe(true)
})

test('非基金与待确认持仓不标记待更新', () => {
  expect(isFundQuoteStale(position({ productType: 'stock', quoteUpToDate: false }))).toBe(false)
  expect(isFundQuoteStale(position({ subscriptionStatus: 'pending', quoteUpToDate: false }))).toBe(false)
})

// 金额格式化工具：统一各页面重复实现的千分位金额格式化。

const formatterCache = new Map<number, Intl.NumberFormat>()

function getFormatter(digits: number) {
  let formatter = formatterCache.get(digits)
  if (!formatter) {
    formatter = new Intl.NumberFormat('zh-CN', {
      minimumFractionDigits: digits,
      maximumFractionDigits: digits,
    })
    formatterCache.set(digits, formatter)
  }
  return formatter
}

/** 非有限数值（NaN/Infinity/非数字字符串）一律按 0 处理，杜绝界面出现 "NaN" */
function toFiniteNumber(value: number | null | undefined) {
  const numeric = Number(value ?? 0)
  return Number.isFinite(numeric) ? numeric : 0
}

/** 千分位金额（无货币符号），digits 默认 2；null/undefined 及非法值按 0 处理 */
export function formatAmount(value: number | null | undefined, digits = 2) {
  return getFormatter(digits).format(toFiniteNumber(value))
}

/** 千分位金额（带 ¥ 货币符号），digits 默认 2；null/undefined 及非法值按 0 处理 */
export function formatCnyAmount(value: number | null | undefined, digits = 2) {
  return toFiniteNumber(value).toLocaleString('zh-CN', {
    style: 'currency',
    currency: 'CNY',
    minimumFractionDigits: digits,
    maximumFractionDigits: digits,
  })
}

/**
 * 四舍五入金额到分（两位小数）。
 * 正整数分运算 + 极小 epsilon 修正，避免 1.005 这类浮点值被错误舍入到 1.00。
 * 用于前端资金试算展示，最终入账值仍以后端 BigDecimal 返回为准。
 */
export function roundToCents(value: number): number {
  if (!Number.isFinite(value)) return NaN
  const sign = value < 0 ? -1 : 1
  const scaled = Math.abs(value) * 100
  return sign * Math.round(scaled + Number.EPSILON * scaled) / 100
}

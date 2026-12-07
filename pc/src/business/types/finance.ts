// 财务页面类型：描述资产概览、日期分组和交易流水的数据结构。
export type TransactionType = 'income' | 'expense' | 'transfer'

export type Transaction = {
  transactionNo?: string
  originalTransactionId?: number | null
  /** 流水 ID。 */
  id?: number
  /** 原始来源类型。 */
  sourceType?: 'transaction' | 'debt_record' | 'human_relation_record' | null
  /** 交易名称。 */
  name: string
  /** 交易发生时间。 */
  time: string
  /** 交易发生原始时间。 */
  occurredAt?: string
  /** 交易分类文案。 */
  category: string
  /** 分类 ID。 */
  categoryId?: number | null
  /** 分类图标 key。 */
  categoryIcon?: string | null
  /** 分类背景色。 */
  categoryColor?: string | null
  /** 账户 ID。 */
  accountId?: number | null
  accountName?: string | null
  /** 摄影支出标记。 */
  photographyExpense?: boolean
  /** 摄影支出关联的摄影订单ID。 */
  photographyOrderId?: number | null
  /** 原始备注。 */
  remark?: string | null
  /** 交易方向，用于决定金额颜色和符号含义。 */
  type: TransactionType
  /** 原始金额。 */
  rawAmount?: number
  /** 已格式化的展示金额。 */
  amount: string
}

export type DayGroup = {
  /** 日期分组标题。 */
  date: string
  /** 当日收入汇总。 */
  income: string
  /** 当日支出汇总。 */
  expense: string
  /** 当日盈余汇总。 */
  surplus: string
  /** 当日交易列表。 */
  transactions: Transaction[]
}

export type FinanceOverview = {
  /** 资产总数。 */
  totalAssets: string
  /** 当月结余。 */
  monthlyBalance: string
  /** 当月收入汇总。 */
  monthlyIncome: string
  /** 当月支出汇总。 */
  monthlyExpense: string
  /** 月预算文案。 */
  budget: string
  /** 预算使用率展示文案。 */
  budgetUsageLabel: string
  /** 预算使用率数值，用于进度条宽度。 */
  budgetUsagePercent: number
  /** 预算是否已经超出。 */
  isBudgetExceeded: boolean
}

<script setup lang="ts">
import { useIdempotentSubmit } from '@/composables/useIdempotentSubmit'
// 记一笔-支出页：记账录入的页面结构与交互。
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import CommonFeedback from '@/components/common/CommonFeedback/index.vue'
import CommonDateTimePicker from '@/components/common/CommonDateTimePicker/index.vue'
import CommonLoading from '@/components/common/CommonLoading/index.vue'
import CommonBottomSheet from '@/components/common/CommonBottomSheet/index.vue'
import MonthPicker from '@/components/common/MonthPicker/index.vue'
import PageHeader from '@/components/common/PageHeader/index.vue'
import CategoryIcon from '@/components/common/CategoryIcon/index.vue'
import SegmentedControl from '@/components/common/SegmentedControl/index.vue'
import SavingsAllocationFields, { type SavingsAllocationDraft } from './components/SavingsAllocationFields.vue'
import ExpenseInlineSelect, {
  type ExpenseInlineSelectOption,
  type ExpenseInlineSelectValue,
} from './components/ExpenseInlineSelect/index.vue'
import {
  createTransaction,
  getAccounts,
  getAccountTypes,
  getCategories,
  updateTransaction,
  getSavingsGoals,
  getTransactionSavingsAllocations,
  type SavingsGoal,
  type Account,
  type Category,
  type TransactionType,
} from '@/api/modules/finance'
import { ApiError } from '@/api/request'
import { getStoredCurrentUser } from '@/utils/current-user'
import { getPhotographyOrders, type PhotographyOrder } from '@/api/modules/tool'
import { formatCurrency, orderTypeLabel } from '@/pages/tools/PhotographyOrdersPage/photographyOrderFormat'

type PrimaryCategoryOption = {
  id: number
  icon: string
  color?: string | null
  label: string
  manage: boolean
}

// 记账类型：顶部支出/收入/转账切换。
const submission = useIdempotentSubmit()

const entryTypeOptions = ['支出', '收入', '转账']
const entryType = ref(entryTypeOptions[0])
const route = useRoute()
const router = useRouter()
function requireUserId(): number {
  const id = getStoredCurrentUser()?.id
  if (id === undefined || id === null) {
    showFeedback('登录状态已失效，请重新登录', 'error')
    void router.push({ path: '/login', query: { redirect: route.fullPath } })
    throw new Error('登录状态已失效')
  }
  return id
}
const editingTransactionId = ref<number | null>(parseRouteNumber(route.query.transactionId))

// 分类数据：支出/收入切换后从后端加载。
const categories = ref<Category[]>([])
const activeParentCategoryId = ref<number | null>(null)
const activeCategoryId = ref<number | null>(null)
const rootCategories = computed(() => categories.value.filter((category) => !category.parentId))
const primaryCategoryOptions = computed<PrimaryCategoryOption[]>(() => [
  ...rootCategories.value.map((category) => ({
    id: category.id,
    icon: category.icon,
    color: category.color,
    label: category.name,
    manage: false,
  })),
  { id: -1, icon: '⚙', label: '管理分类', manage: true },
])
const secondaryCategoryOptions = computed(() => categories.value
  .filter((category) => category.parentId === activeParentCategoryId.value)
  .map((category) => ({
    id: category.id,
    icon: category.icon,
    color: category.color,
    fallbackIcon: categories.value.find((parent) => parent.id === category.parentId)?.icon ?? null,
    fallbackColor: categories.value.find((parent) => parent.id === category.parentId)?.color ?? null,
    label: category.name,
  })))
// 表单数据：账户、时间、备注和金额。
const accountId = ref<number | null>(null)
const accountOptions = ref<Account[]>([])
const transferOutAccount = ref<number | null>(null)
const transferInAccount = ref<number | null>(null)
const accountSelectOptions = computed<ExpenseInlineSelectOption[]>(() => (
  accountOptions.value.map((account) => ({
    label: account.name,
    value: account.id,
    description: formatAccountBalance(account.currentBalance),
  }))
))
const entryTime = ref(formatDateTimeLocal(new Date()))
const note = ref('')
const photographyExpense = ref(false)
// 摄影支出的可选关联订单：null 表示不关联具体订单
const photographyOrderId = ref<number | null>(null)
const photographyOrders = ref<PhotographyOrder[]>([])
// 关联订单选择弹窗：支持按月份筛选订单，默认当前月份
const showOrderModal = ref(false)
const orderFilterMonth = ref(formatCurrentMonth())
const filteredMonthOrders = computed(() =>
  photographyOrders.value.filter((order) => formatOrderOptionDate(order.shootAt).slice(0, 7) === orderFilterMonth.value),
)
const selectedOrderLabel = computed(() => {
  if (!photographyOrderId.value) return '不关联订单'
  const order = photographyOrders.value.find((item) => item.id === photographyOrderId.value)
  if (!order) return '已选订单'
  return `${formatOrderOptionDate(order.shootAt)} ${orderTypeLabel(order.orderType)}`
})
const showMore = ref(false)
const amountInput = ref('0.00')
const loading = ref(true)
const formReady = ref(false)
const saving = ref(false)
const savingsGoals = ref<SavingsGoal[]>([])
const outgoingAllocations = ref<SavingsAllocationDraft[]>([])
const incomingAllocations = ref<SavingsAllocationDraft[]>([])
const showFeedbackModal = ref(false)
const feedbackMessage = ref('')
const feedbackType = ref<'success' | 'error'>('success')

// 数字键盘：用于金额输入的按钮布局。
const keypadRows = [
  ['1', '2', '3', '删'],
  ['4', '5', '6', '清空'],
  ['7', '8', '9', '再记'],
  ['.', '0', '+', '保存'],
]

const amountDisplay = computed(() => `${amountInput.value}`)
const transactionType = computed<TransactionType>(() => {
  if (entryType.value === '收入') return 'income'
  if (entryType.value === '转账') return 'transfer'
  return 'expense'
})
const selectedCategory = computed(() => categories.value.find((category) => category.id === activeCategoryId.value))
const selectedAccount = computed(() => accountOptions.value.find((account) => account.id === accountId.value))
const transferOutSelectedAccount = computed(() => accountOptions.value.find((account) => account.id === transferOutAccount.value))
const isEditing = computed(() => editingTransactionId.value !== null)
const backTo = computed(() => parseRouteText(route.query.redirect) || '/finance')
const accountSelectValue = computed<ExpenseInlineSelectValue>({
  get: () => accountId.value,
  set: (value) => {
    if (typeof value === 'number') {
      accountId.value = value
      return
    }
    if (typeof value === 'string' && value) {
      const parsed = Number(value)
      accountId.value = Number.isFinite(parsed) ? parsed : null
      return
    }
    accountId.value = null
  },
})
const transferOutSelectValue = computed<ExpenseInlineSelectValue>({
  get: () => transferOutAccount.value,
  set: (value) => {
    transferOutAccount.value = typeof value === 'number'
      ? value
      : typeof value === 'string' && value
        ? Number(value)
        : null
  },
})
const transferInSelectValue = computed<ExpenseInlineSelectValue>({
  get: () => transferInAccount.value,
  set: (value) => {
    transferInAccount.value = typeof value === 'number'
      ? value
      : typeof value === 'string' && value
        ? Number(value)
        : null
  },
})
const canSave = computed(() => {
  if (loading.value || !formReady.value || saving.value || Number(amountInput.value) <= 0) {
    return false
  }
  if (entryType.value === '转账') {
    return (
      transferOutAccount.value !== null &&
      transferInAccount.value !== null &&
      transferOutAccount.value !== transferInAccount.value
    )
  }
  return accountId.value !== null && activeCategoryId.value !== null
})

onMounted(() => {
  applyRouteEntryType()
  loadEntryOptions()
})

watch(entryType, () => {
  outgoingAllocations.value = []; incomingAllocations.value = []
  closeFeedback()
  if (entryType.value !== '转账') {
    loadCategories()
  }
})
watch(accountId, () => { outgoingAllocations.value = []; incomingAllocations.value = [] })
watch(transferOutAccount, () => { outgoingAllocations.value = [] })
watch(transferInAccount, () => { incomingAllocations.value = [] })
watch(photographyExpense, (checked) => {
  if (!checked) {
    photographyOrderId.value = null
    return
  }
  if (photographyOrders.value.length === 0) {
    void loadPhotographyOrders()
  }
})

// 摄影订单列表懒加载：仅勾选摄影支出时拉取，失败不阻塞记账
async function loadPhotographyOrders() {
  try {
    photographyOrders.value = await getPhotographyOrders({ userId: requireUserId(), status: 'all' })
  } catch {
    photographyOrders.value = []
  }
}

function formatOrderOptionDate(value: string) {
  return (value ?? '').slice(0, 10)
}

function formatCurrentMonth() {
  const now = new Date()
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`
}

function orderStatusText(status: string) {
  return status === 'shot' ? '已拍摄' : status === 'cancelled' ? '已取消' : '未拍摄'
}

function orderWeekdayLabel(value: string) {
  const dateText = (value ?? '').slice(0, 10)
  const matched = /^(\d{4})-(\d{2})-(\d{2})$/.exec(dateText)
  if (!matched) return ''
  const date = new Date(Number(matched[1]), Number(matched[2]) - 1, Number(matched[3]))
  return ['周日', '周一', '周二', '周三', '周四', '周五', '周六'][date.getDay()] ?? ''
}

function openOrderModal() {
  if (photographyOrders.value.length === 0) {
    void loadPhotographyOrders()
  }
  showOrderModal.value = true
}

function chooseOrder(orderId: number | null) {
  photographyOrderId.value = orderId
  showOrderModal.value = false
}

function selectCategory(item: { id: number; manage: boolean }) {
  if (item.manage) {
    router.push('/finance/categories')
    return
  }

  activeParentCategoryId.value = item.id
  syncActiveLeafCategory(item.id, activeCategoryId.value)
}

function selectSecondaryCategory(categoryId: number) {
  activeCategoryId.value = categoryId
}

async function onKeypadPress(key: string) {
  if (key === '删') {
    amountInput.value = amountInput.value.length > 1 ? amountInput.value.slice(0, -1) : '0'
    return
  }

  if (key === '清空') {
    amountInput.value = '0.00'
    return
  }

  if (key === '保存' || key === '再记') {
    await saveTransaction()
    return
  }

  if (key === '+') return

  if (amountInput.value === '0.00') {
    amountInput.value = key === '.' ? '0.' : key
    return
  }

  if (key === '.' && amountInput.value.includes('.')) return

  amountInput.value += key
}

async function loadEntryOptions() {
  loading.value = true
  formReady.value = false
  closeFeedback()

  try {
    await Promise.all([loadCashAccounts(), loadCategories(), loadSavingsGoals()])
    applyEditingFormValues()
    await nextTick()
    if (editingTransactionId.value) {
      const allocations = await getTransactionSavingsAllocations(editingTransactionId.value)
      const rows = allocations.map(item => ({ goalId: item.goalId, amount: String(item.amount) }))
      incomingAllocations.value = rows.filter(row => allocations.find(a => a.goalId === row.goalId)?.direction === 'deposit')
      outgoingAllocations.value = rows.filter(row => allocations.find(a => a.goalId === row.goalId)?.direction === 'withdrawal')
    }
    formReady.value = true
  } catch (error) {
    showFeedback(errorMessage(error), 'error')
  } finally {
    loading.value = false
  }
}

async function loadSavingsGoals() { savingsGoals.value = await getSavingsGoals() }

function allocationsForSave(amount: number) {
  const outgoing = entryType.value === '收入' ? [] : outgoingAllocations.value
  const incoming = entryType.value === '支出' ? [] : incomingAllocations.value
  for (const rows of [outgoing, incoming]) {
    let total = 0
    for (const row of rows) {
      if (!row.goalId || !/^\d{1,16}(\.\d{1,2})?$/.test(row.amount.trim()) || Number(row.amount) <= 0)
        throw new Error('请填写有效的目标分配金额，最多两位小数')
      total += Math.round(Number(row.amount) * 100)
    }
    if (total > Math.round(amount * 100)) throw new Error('目标计入或扣减总额不能超过本笔流水金额')
  }
  // 储蓄目标为纯记录：扣减列表方向为 withdrawal，计入列表方向为 deposit，转账依赖该方向。
  return [...outgoing.map(row => ({ goalId: row.goalId!, amount: Number(row.amount), direction: 'withdrawal' as const })),
    ...incoming.map(row => ({ goalId: row.goalId!, amount: Number(row.amount), direction: 'deposit' as const }))]
}

async function loadCashAccounts() {
  const accountTypes = await getAccountTypes({ status: 'active' })
  const cashType = accountTypes.find((type) => type.code === 'cash')
  if (!cashType) {
    accountOptions.value = []
    accountId.value = null
    throw new Error('现金账户类型不存在')
  }

  accountOptions.value = await getAccounts({
    userId: requireUserId(),
    accountTypeId: cashType.id,
    status: 'active',
  })
  const nextAccountId = accountOptions.value[0]?.id ?? null
  const nextTransferOutAccountId = accountOptions.value[0]?.id ?? null
  const nextTransferInAccountId = accountOptions.value[1]?.id ?? accountOptions.value[0]?.id ?? null

  accountId.value = nextAccountId
  transferOutAccount.value = nextTransferOutAccountId
  transferInAccount.value = nextTransferInAccountId
}

async function loadCategories() {
  const previousParentId = activeParentCategoryId.value
  const previousCategoryId = activeCategoryId.value
  // 转账不需要分类，分类类型只可能是支出或收入
  const categoryType: 'expense' | 'income' = transactionType.value === 'income' ? 'income' : 'expense'
  categories.value = await getCategories({
    userId: requireUserId(),
    type: categoryType,
    status: 'active',
  })
  syncSelectedCategories(previousParentId, previousCategoryId)
}

async function saveTransaction() {
  if (saving.value) return
  if (!formReady.value || loading.value) { showFeedback('请等待账户和储蓄目标加载完成后再保存', 'error'); return }
  const rawAmount = amountInput.value.trim()
  if (!/^\d{1,12}(\.\d{1,2})?$/.test(rawAmount)) {
    showFeedback('金额格式有误：最多两位小数、整数部分不超过 12 位', 'error')
    return
  }
  const amount = Number(rawAmount)
  if (amount <= 0) {
    showFeedback('请输入大于0的金额', 'error')
    return
  }

  if (entryType.value === '转账') {
    await saveTransferTransaction(amount)
    return
  }

  if (!canSave.value || accountId.value === null || activeCategoryId.value === null) {
    showFeedback('请填写金额、账户和分类', 'error')
    return
  }

  if (!isEditing.value && transactionType.value === 'expense' && selectedAccount.value && amount > Number(selectedAccount.value.currentBalance)) {
    showFeedback('账户余额不足', 'error')
    return
  }

  saving.value = true
  closeFeedback()

  try {
    const payload = {
      userId: requireUserId(),
      type: transactionType.value,
      amount,
      currencyCode: selectedAccount.value?.currencyCode ?? 'CNY',
      accountId: accountId.value,
      categoryId: activeCategoryId.value,
      photographyExpense: transactionType.value === 'expense' ? photographyExpense.value : false,
      photographyOrderId: transactionType.value === 'expense' && photographyExpense.value ? photographyOrderId.value : null,
      title: note.value.trim() || selectedCategory.value?.name,
      remark: note.value.trim() || null,
      occurredAt: entryTime.value,
      savingsAllocations: allocationsForSave(amount),
    }

    if (isEditing.value && editingTransactionId.value) {
      await updateTransaction(editingTransactionId.value, payload)
      showFeedback('修改成功', 'success')
    } else {
      await createTransaction(submission.withRequestId(payload))
      submission.reset()
      amountInput.value = '0.00'
      note.value = ''
      photographyExpense.value = false
      photographyOrderId.value = null
      outgoingAllocations.value = []; incomingAllocations.value = []
      showFeedback('新增成功', 'success')
      await Promise.all([loadCashAccounts(), loadSavingsGoals()])
    }
  } catch (error) {
    showFeedback(errorMessage(error), 'error')
  } finally {
    saving.value = false
  }
}

async function saveTransferTransaction(amount: number) {
  if (transferOutAccount.value === null || transferInAccount.value === null) {
    showFeedback('请选择转出账户和转入账户', 'error')
    return
  }
  if (transferOutAccount.value === transferInAccount.value) {
    showFeedback('转出账户和转入账户不能相同', 'error')
    return
  }
  if (!isEditing.value && transferOutSelectedAccount.value && amount > Number(transferOutSelectedAccount.value.currentBalance)) {
    showFeedback('转出账户余额不足', 'error')
    return
  }

  saving.value = true
  closeFeedback()

  try {
    const payload = {
      userId: requireUserId(),
      type: 'transfer' as TransactionType,
      amount,
      currencyCode: transferOutSelectedAccount.value?.currencyCode ?? 'CNY',
      fromAccountId: transferOutAccount.value,
      toAccountId: transferInAccount.value,
      remark: note.value.trim() || null,
      occurredAt: entryTime.value,
      savingsAllocations: allocationsForSave(amount),
    }

    if (isEditing.value && editingTransactionId.value) {
      await updateTransaction(editingTransactionId.value, payload)
      showFeedback('修改成功', 'success')
    } else {
      await createTransaction(submission.withRequestId(payload))
      submission.reset()
      amountInput.value = '0.00'
      note.value = ''
      outgoingAllocations.value = []; incomingAllocations.value = []
      showFeedback('转账成功', 'success')
      await Promise.all([loadCashAccounts(), loadSavingsGoals()])
    }
  } catch (error) {
    showFeedback(errorMessage(error), 'error')
  } finally {
    saving.value = false
  }
}

function showFeedback(message: string, type: 'success' | 'error') {
  feedbackMessage.value = message
  feedbackType.value = type
  showFeedbackModal.value = true
}

function closeFeedback() {
  showFeedbackModal.value = false
}

function errorMessage(error: unknown) {
  if (error instanceof ApiError || error instanceof Error) {
    return error.message
  }
  return '操作失败，请稍后再试'
}

function formatDateTimeLocal(date: Date) {
  const pad = (value: number) => String(value).padStart(2, '0')
  return [
    date.getFullYear(),
    pad(date.getMonth() + 1),
    pad(date.getDate()),
  ].join('-') + `T${pad(date.getHours())}:${pad(date.getMinutes())}`
}

function formatAccountBalance(value: number) {
  const amount = Number(value)
  if (!Number.isFinite(amount)) {
    return '0.00'
  }
  return new Intl.NumberFormat('zh-CN', {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(amount)
}

function applyRouteEntryType() {
  const type = parseRouteText(route.query.type)
  if (type === 'income') {
    entryType.value = '收入'
    return
  }
  if (type === 'expense') {
    entryType.value = '支出'
  }
  if (type === 'transfer') entryType.value = '转账'
}

function applyEditingFormValues() {
  if (!isEditing.value) {
    return
  }

  const amount = parseRouteNumber(route.query.amount)
  if (amount !== null) {
    amountInput.value = amount.toFixed(2)
  }

  const routeAccountId = parseRouteNumber(route.query.accountId)
  if (routeAccountId !== null && accountOptions.value.some((account) => account.id === routeAccountId)) {
    accountId.value = routeAccountId
  }
  const fromId = parseRouteNumber(route.query.fromAccountId), toId = parseRouteNumber(route.query.toAccountId)
  if (fromId !== null) transferOutAccount.value = fromId
  if (toId !== null) transferInAccount.value = toId

  const routeCategoryId = parseRouteNumber(route.query.categoryId)
  if (routeCategoryId !== null) {
    const matchedCategory = categories.value.find((category) => category.id === routeCategoryId)
    if (matchedCategory) {
      activeParentCategoryId.value = matchedCategory.parentId ?? matchedCategory.id
      activeCategoryId.value = matchedCategory.id
    }
  }

  const occurredAt = parseRouteText(route.query.occurredAt)
  if (occurredAt) {
    entryTime.value = occurredAt.slice(0, 16)
  }

  note.value = parseRouteText(route.query.remark) ?? ''
  photographyExpense.value = parseRouteText(route.query.photographyExpense) === 'true'
  const routePhotographyOrderId = parseRouteNumber(route.query.photographyOrderId)
  photographyOrderId.value = routePhotographyOrderId !== null && routePhotographyOrderId > 0 ? routePhotographyOrderId : null
  showMore.value = photographyExpense.value
}

function parseRouteText(value: unknown) {
  if (Array.isArray(value)) {
    return typeof value[0] === 'string' ? value[0] : ''
  }
  return typeof value === 'string' ? value : ''
}

function parseRouteNumber(value: unknown) {
  const raw = parseRouteText(value)
  if (!raw) {
    return null
  }
  const parsed = Number(raw)
  return Number.isFinite(parsed) ? parsed : null
}

function syncSelectedCategories(preferredParentId: number | null, preferredCategoryId: number | null) {
  if (rootCategories.value.length === 0) {
    activeParentCategoryId.value = null
    activeCategoryId.value = null
    return
  }

  const nextParent = rootCategories.value.find((category) => category.id === preferredParentId) ?? rootCategories.value[0]
  activeParentCategoryId.value = nextParent.id
  syncActiveLeafCategory(nextParent.id, preferredCategoryId)
}

function syncActiveLeafCategory(parentId: number, preferredCategoryId: number | null) {
  const childCategories = categories.value.filter((category) => category.parentId === parentId)
  if (childCategories.length === 0) {
    activeCategoryId.value = parentId
    return
  }

  activeCategoryId.value = childCategories.find((category) => category.id === preferredCategoryId)?.id ?? childCategories[0].id
}
</script>

<template>
  <section class="expense-entry-page" aria-label="记一笔-支出">
    <CommonFeedback
      v-model="showFeedbackModal"
      :message="feedbackMessage"
      :type="feedbackType"
    />

    <PageHeader :title="isEditing ? '修改记录' : '记一笔'" :back-to="backTo" back-label="返回上一页" />

    <div class="expense-scroll-area">
    <SegmentedControl v-model="entryType" :options="entryTypeOptions" label="记账类型切换" />

    <section class="expense-amount-card" aria-label="金额">
      <p>{{ amountDisplay }}</p>
    </section>

    <section v-if="entryType !== '转账'" class="expense-detail-card" aria-label="分类与详情">
      <CommonLoading v-if="loading" />
      <div class="category-section">
        <div class="category-grid">
          <button
            v-for="item in primaryCategoryOptions"
            :key="item.id"
            type="button"
            :class="['category-item', { active: !item.manage && activeParentCategoryId === item.id }]"
            @click="selectCategory(item)"
          >
            <CategoryIcon
              v-if="!item.manage"
              :icon="item.icon"
              :color="item.color"
              :name="item.label"
              :size="28"
            />
            <span v-else class="category-manage-icon" aria-hidden="true">⚙</span>
            <strong>{{ item.label }}</strong>
          </button>
        </div>
      </div>

      <template v-if="secondaryCategoryOptions.length > 0">
        <div class="expense-divider"></div>
        <div class="category-section">
          <div class="category-grid">
            <button
              v-for="item in secondaryCategoryOptions"
              :key="item.id"
              type="button"
              :class="['category-item', { active: activeCategoryId === item.id }]"
              @click="selectSecondaryCategory(item.id)"
            >
              <CategoryIcon
                :icon="item.icon"
                :fallback-icon="item.fallbackIcon"
                :color="item.color"
                :fallback-color="item.fallbackColor"
                :name="item.label"
                :size="28"
              />
              <strong>{{ item.label }}</strong>
            </button>
          </div>
        </div>
      </template>

      <div class="expense-info-row">
        <span>账户</span>
        <ExpenseInlineSelect
          class="expense-inline-select--wide"
          v-model="accountSelectValue"
          label="账户"
          placeholder="请选择账户"
          :options="accountSelectOptions"
          :disabled="loading || accountSelectOptions.length === 0"
        />
      </div>
      <SavingsAllocationFields v-if="entryType === '收入'" v-model="incomingAllocations" :goals="savingsGoals" label="计入储蓄目标" :show-optional="false" :disabled="loading || saving" />
      <div class="expense-divider"></div>
      <div class="expense-info-row">
        <span>时间</span>
        <CommonDateTimePicker
          v-model="entryTime"
          class="expense-time-control"
          label="选择时间"
        />
      </div>
      <div class="expense-divider"></div>
      <label class="expense-info-row expense-note-input-wrap">
        <span>备注</span>
        <input
          v-model="note"
          class="expense-note-input"
          type="text"
          placeholder="输入备注内容"
          aria-label="输入备注"
        />
      </label>
      <div v-if="entryType === '支出' && showMore" class="expense-more-fields">
        <label class="expense-info-row expense-photography-row">
          <span>摄影支出</span>
          <input
            v-model="photographyExpense"
            type="checkbox"
            class="expense-photography-checkbox"
            aria-label="标记为摄影支出"
          />
        </label>
        <button
          v-if="photographyExpense"
          type="button"
          class="expense-info-row expense-order-trigger"
          :disabled="loading"
          aria-label="选择关联摄影订单"
          @click="openOrderModal"
        >
          <span>关联订单</span>
          <strong :class="{ 'expense-order-trigger-empty': !photographyOrderId }">{{ selectedOrderLabel }}</strong>
        </button>
        <SavingsAllocationFields v-model="outgoingAllocations" :goals="savingsGoals" label="扣减储蓄目标" :show-optional="false" :disabled="loading || saving" />
      </div>
      <button v-if="entryType === '支出'" type="button" class="expense-more-button" @click="showMore = !showMore">
        {{ showMore ? '收起' : '更多' }}
      </button>
    </section>

    <section v-else class="expense-detail-card transfer-detail-card" aria-label="转账详情">
      <div class="expense-info-row transfer-row">
        <span>转出账户</span>
        <ExpenseInlineSelect
          class="expense-inline-select--wide"
          v-model="transferOutSelectValue"
          label="转出账户"
          placeholder="请选择账户"
          :options="accountSelectOptions"
          :disabled="loading || accountSelectOptions.length === 0"
        />
      </div>
      <div class="expense-divider"></div>
      <div class="expense-info-row transfer-row">
        <span>转入账户</span>
        <ExpenseInlineSelect
          class="expense-inline-select--wide"
          v-model="transferInSelectValue"
          label="转入账户"
          placeholder="请选择账户"
          :options="accountSelectOptions"
          :disabled="loading || accountSelectOptions.length === 0"
        />
      </div>
      <SavingsAllocationFields v-model="outgoingAllocations" :goals="savingsGoals" label="转出扣减目标" :show-optional="false" :disabled="loading || saving" />
      <SavingsAllocationFields v-model="incomingAllocations" :goals="savingsGoals" label="转入计入目标" :show-optional="false" :disabled="loading || saving" />
      <div class="expense-divider"></div>
      <div class="expense-info-row">
        <span>时间</span>
        <CommonDateTimePicker
          v-model="entryTime"
          class="expense-time-control"
          label="选择时间"
        />
      </div>
      <div class="expense-divider"></div>
      <label class="expense-info-row expense-note-input-wrap">
        <span>备注</span>
        <input
          v-model="note"
          class="expense-note-input"
          type="text"
          placeholder="输入备注内容"
          aria-label="输入转账备注"
        />
      </label>
    </section>
    </div>

    <section class="expense-keypad" aria-label="数字键盘">
      <div v-for="(row, rowIndex) in keypadRows" :key="`row-${rowIndex}`" class="expense-keypad-row">
        <button
          v-for="key in row"
          :key="key"
          type="button"
          :class="[
            'expense-keypad-key',
            { 'key-muted': key === '删' || key === '清空' || key === '再记' },
            { 'key-save': key === '保存' },
          ]"
          :disabled="saving && (key === '保存' || key === '再记')"
          @click="onKeypadPress(key)"
        >
          {{ saving && key === '保存' ? '保存中' : key }}
        </button>
      </div>
    </section>
  </section>

  <CommonBottomSheet v-model="showOrderModal" title="关联摄影订单" compact>
    <MonthPicker class="order-pick-month" v-model="orderFilterMonth" />
    <div class="order-pick-list">
      <button
        type="button"
        :class="['order-pick-item', { active: !photographyOrderId }]"
        @click="chooseOrder(null)"
      >
        <span class="order-pick-copy">
          <strong>不关联订单</strong>
          <span>仅计入摄影支出总览成本</span>
        </span>
        <span class="order-pick-check" aria-hidden="true"></span>
      </button>
      <button
        v-for="order in filteredMonthOrders"
        :key="order.id"
        type="button"
        :class="['order-pick-item', { active: photographyOrderId === order.id }]"
        @click="chooseOrder(order.id)"
      >
        <span class="order-pick-copy">
          <strong>{{ formatOrderOptionDate(order.shootAt).slice(5) }} {{ orderTypeLabel(order.orderType) }}</strong>
          <span>{{ orderWeekdayLabel(order.shootAt) }} · {{ orderStatusText(order.status) }} · {{ formatCurrency(order.totalAmount) }}</span>
        </span>
        <span class="order-pick-check" aria-hidden="true"></span>
      </button>
    </div>
    <p v-if="filteredMonthOrders.length === 0" class="order-pick-empty">{{ orderFilterMonth }} 暂无摄影订单，可切换月份查看</p>
  </CommonBottomSheet>
</template>

<style scoped lang="scss" src="./style.scss"></style>

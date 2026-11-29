<script setup lang="ts">
import { useIdempotentSubmit } from '@/composables/useIdempotentSubmit'
// 记一笔-支出页：还原 Pencil「记一笔-支出」页面结构与交互。
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import CommonFeedback from '@/components/common/CommonFeedback/index.vue'
import CommonDateTimePicker from '@/components/common/CommonDateTimePicker/index.vue'
import CommonLoading from '@/components/common/CommonLoading/index.vue'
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
const currentUserId = computed(() => getStoredCurrentUser()?.id ?? 1)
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
const showMore = ref(false)
const amountInput = ref('0.00')
const loading = ref(true)
const formReady = ref(false)
const saving = ref(false)
const savingsGoals = ref<SavingsGoal[]>([])
const outgoingAllocations = ref<SavingsAllocationDraft[]>([])
const incomingAllocations = ref<SavingsAllocationDraft[]>([])
const eligibleOutgoingGoals = computed(() => savingsGoals.value.filter(goal => goal.accountId === (entryType.value === '转账' ? transferOutAccount.value : accountId.value)))
const eligibleIncomingGoals = computed(() => savingsGoals.value.filter(goal => goal.accountId === (entryType.value === '转账' ? transferInAccount.value : accountId.value)))
const currentReserved = computed(() => savingsGoals.value.filter(goal => goal.accountId === accountId.value).reduce((sum, goal) => sum + Number(goal.currentAmount), 0))
const currentAvailable = computed(() => Math.max(0, Number(selectedAccount.value?.currentBalance ?? 0) - currentReserved.value))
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
      incomingAllocations.value = rows.filter(row => entryType.value !== '支出' && eligibleIncomingGoals.value.some(goal => goal.id === row.goalId))
      outgoingAllocations.value = rows.filter(row => entryType.value !== '收入' && eligibleOutgoingGoals.value.some(goal => goal.id === row.goalId))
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
  return [...outgoing, ...incoming].map(row => ({ goalId: row.goalId!, amount: Number(row.amount) }))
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
    userId: currentUserId.value,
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
    userId: currentUserId.value,
    type: categoryType,
    status: 'active',
  })
  syncSelectedCategories(previousParentId, previousCategoryId)
}

async function saveTransaction() {
  if (saving.value) return
  if (!formReady.value || loading.value) { showFeedback('请等待账户和储蓄目标加载完成后再保存', 'error'); return }
  const amount = Number(amountInput.value)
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
      userId: currentUserId.value,
      type: transactionType.value,
      amount,
      currencyCode: selectedAccount.value?.currencyCode ?? 'CNY',
      accountId: accountId.value,
      categoryId: activeCategoryId.value,
      photographyExpense: transactionType.value === 'expense' ? photographyExpense.value : false,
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
      userId: currentUserId.value,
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
      <p v-if="currentReserved > 0" class="expense-reservation-hint">当前可用 {{ formatAccountBalance(currentAvailable) }} · 目标预留 {{ formatAccountBalance(currentReserved) }}</p>
      <SavingsAllocationFields v-if="entryType === '收入'" v-model="incomingAllocations" :goals="eligibleIncomingGoals" label="计入储蓄目标" :show-optional="false" :disabled="loading || saving" />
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
        <SavingsAllocationFields v-model="outgoingAllocations" :goals="eligibleOutgoingGoals" label="扣减储蓄目标" :show-optional="false" :disabled="loading || saving" />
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
      <SavingsAllocationFields v-model="outgoingAllocations" :goals="eligibleOutgoingGoals" label="转出扣减目标" :show-optional="false" :disabled="loading || saving" />
      <SavingsAllocationFields v-model="incomingAllocations" :goals="eligibleIncomingGoals" label="转入计入目标" :show-optional="false" :disabled="loading || saving" />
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
</template>

<style scoped lang="scss" src="./style.scss"></style>

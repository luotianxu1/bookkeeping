<script setup lang="ts">
import { formatAmount as formatNumberAmount } from '@/utils/format'
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import CommonButton from '@/components/common/CommonButton/index.vue'
import CommonFeedback from '@/components/common/CommonFeedback/index.vue'
import CommonHeaderActionButton from '@/components/common/CommonHeaderActionButton/index.vue'
import CommonLoading from '@/components/common/CommonLoading/index.vue'
import CommonModal from '@/components/common/CommonModal/index.vue'
import CommonInput from '@/components/common/CommonInput/index.vue'
import CommonSelect from '@/components/common/CommonSelect/index.vue'
import CommonSwitch from '@/components/common/CommonSwitch/index.vue'
import AccountIcon from '@/components/common/AccountIcon/index.vue'
import FloatingAddButton from '@/components/common/FloatingAddButton/index.vue'
import PageHeader from '@/components/common/PageHeader/index.vue'
import AmountText from '@/components/common/AmountText/index.vue'
import {
  createAccount,
  deleteAccount,
  getAccounts,
  getAccountTypes,
  getInvestmentPositions,
  getInvestmentSummary,
  type Account,
  type AccountType,
  type InvestmentPosition,
  type InvestmentSummary,
  updateAccount,
} from '@/api/modules/finance'
import { getStoredCurrentUser } from '@/utils/current-user'
import {
  DEFAULT_INVESTMENT_ACCOUNT_ICON,
  allAccountIconOptions,
  resolveInvestmentAccountIcon,
} from '@/data/account-icons'
import { getErrorMessage } from '@/api/request'

type InvestmentAccountCard = {
  account: Account
  accountId: number
  name: string
  marketValue: number
  stockCount: number
  fundCount: number
  dayProfit: number | null
  hasStaleFundQuote: boolean
  totalProfit: number
}

type DeleteTarget = {
  id: number
  name: string
}

function formatAmount(value: number, digits = 2) {
  return formatNumberAmount(Math.abs(value), digits)
}

const router = useRouter()

const accounts = ref<Account[]>([])
const accountTypes = ref<AccountType[]>([])
const positions = ref<InvestmentPosition[]>([])
const summary = ref<InvestmentSummary>({
  userId: 0,
  totalMarketValue: 0,
  dayProfit: 0,
  dayProfitRate: 0,
  holdingProfit: 0,
  holdingProfitRate: 0,
  cumulativeProfit: 0,
  cumulativeProfitRate: 0,
  lastSyncedAt: null,
})
const isLoading = ref(true)
const isManageMode = ref(false)
const pageError = ref('')
const showFeedbackModal = ref(false)
const feedbackMessage = ref('')
const feedbackType = ref<'success' | 'error'>('success')
const showAccountModal = ref(false)
const showDeleteModal = ref(false)
const isSavingAccount = ref(false)
const isDeleting = ref(false)
const accountFormError = ref('')
const deleteError = ref('')
const editingAccount = ref<Account | null>(null)
const deletingTarget = ref<DeleteTarget | null>(null)
const accountName = ref('')
const accountIcon = ref(DEFAULT_INVESTMENT_ACCOUNT_ICON)
const accountRemark = ref('')
const includeInNetWorth = ref(true)

const INVESTMENT_ACCOUNT_CODE = 'investment'

const investmentAccountType = computed(() =>
  accountTypes.value.find((type) => type.code === INVESTMENT_ACCOUNT_CODE) ?? null,
)
const accountModalTitle = computed(() => (editingAccount.value ? '修改投资账户' : '新增投资账户'))
const accountSubmitLabel = computed(() => (editingAccount.value ? '保存账户' : '新增账户'))

const visiblePositions = computed(() =>
  positions.value.filter((position) => shouldDisplayHolding(position)),
)

const positionGroups = computed(() => {
  const grouped = new Map<number, InvestmentPosition[]>()
  for (const position of visiblePositions.value) {
    const list = grouped.get(position.accountId) ?? []
    list.push(position)
    grouped.set(position.accountId, list)
  }
  return grouped
})

const investmentAccountCards = computed<InvestmentAccountCard[]>(() =>
  accounts.value.map((account) => {
    const accountPositions = positionGroups.value.get(account.id) ?? []
    const stockCount = accountPositions.filter((position) => position.productType === 'stock').length
    const fundCount = accountPositions.filter((position) => position.productType === 'fund').length
    // 净值待更新的基金不参与当日盈亏合计，避免把昨日净值涨跌计入"今日盈亏"
    const dayProfitPositions = accountPositions.filter((position) =>
      position.dayProfit !== null && position.dayProfit !== undefined && !isFundQuoteStale(position))
    const hasStaleFundQuote = accountPositions.some((position) => isFundQuoteStale(position))

    return {
      account,
      accountId: account.id,
      name: account.name,
      marketValue: Number(account.currentBalance ?? 0),
      stockCount,
      fundCount,
      dayProfit: dayProfitPositions.length > 0
        ? dayProfitPositions.reduce((total, position) => total + Number(position.dayProfit), 0)
        : null,
      hasStaleFundQuote,
      // 后端累计收益已含浮盈（已实现+分红+持仓盈亏），直接累加
      totalProfit: accountPositions.reduce(
        (total, position) => total + Number(position.cumulativeProfit ?? 0),
        0,
      ),
    }
  }),
)

const totalSummaryProfit = computed(() => Number(summary.value.cumulativeProfit ?? 0))
const totalSummaryProfitRate = computed(() => {
  // 分母优先累计投入，旧数据回退（总市值 − 持仓盈亏）≈ 持仓成本
  const investedAmount = Number(summary.value.investedAmount ?? 0)
  const fallbackBase = Number(summary.value.totalMarketValue ?? 0) - Number(summary.value.holdingProfit ?? 0)
  const currentCostAmount = Math.max(investedAmount, fallbackBase)
  if (!Number.isFinite(currentCostAmount) || currentCostAmount <= 0) {
    return 0
  }
  return (totalSummaryProfit.value / currentCostAmount) * 100
})
const summaryDayProfitText = computed(() =>
  summary.value.dayProfit === null || summary.value.dayProfit === undefined ? '待更新' : formatMetricAmount(summary.value.dayProfit),
)
const summaryDayProfitRateText = computed(() =>
  summary.value.dayProfitRate === null || summary.value.dayProfitRate === undefined ? '待更新' : `${formatMetricAmount(summary.value.dayProfitRate)}%`,
)

const summaryMetrics = computed(() => [
  { label: '持仓盈亏', value: summary.value.holdingProfit, isRate: false },
  { label: '持仓盈亏率', value: summary.value.holdingProfitRate, isRate: true },
  { label: '累计总收益', value: totalSummaryProfit.value, isRate: false },
  { label: '累计总收益率', value: totalSummaryProfitRate.value, isRate: true },
])

onMounted(() => {
  void loadInvestmentAccounts()
})

async function loadInvestmentAccounts() {
  const currentUser = getStoredCurrentUser()
  if (!currentUser) {
    pageError.value = '请先登录后查看投资账户'
    isLoading.value = false
    return
  }

  isLoading.value = true
  pageError.value = ''

  try {
    const [accountList, typeList, summaryData, positionList] = await Promise.all([
      getAccounts({ userId: currentUser.id, status: 'active' }),
      getAccountTypes({ status: 'active' }),
      getInvestmentSummary({ userId: currentUser.id }),
      getInvestmentPositions({ userId: currentUser.id }),
    ])
    accounts.value = accountList.filter((account) => account.accountTypeCode === 'investment')
    accountTypes.value = typeList
    positions.value = positionList
    summary.value = summaryData
  } catch (error) {
    const message = getErrorMessage(error, '投资账户加载失败')
    pageError.value = message
    showFeedback(message, 'error')
  } finally {
    isLoading.value = false
  }
}

function openInvestmentAccountDetail(accountId: number) {
  if (isManageMode.value) {
    return
  }
  router.push(`/finance/accounts/investment/${accountId}`)
}

function isPendingSubscription(position: InvestmentPosition) {
  return position.subscriptionStatus === 'pending'
}

function hasConfirmedHoldingQuantity(position: InvestmentPosition) {
  const quantity = Number(position.holdingQuantity ?? 0)
  return Number.isFinite(quantity) && quantity > 0
}

function shouldDisplayHolding(position: InvestmentPosition) {
  // 份额为 0 的持仓（已清仓）不在持仓列表展示，历史收益在清仓页与汇总中体现
  return hasConfirmedHoldingQuantity(position) || isPendingSubscription(position)
}

function toggleManageMode() {
  isManageMode.value = !isManageMode.value
}

function openCreateAccountModal() {
  editingAccount.value = null
  accountName.value = ''
  accountIcon.value = DEFAULT_INVESTMENT_ACCOUNT_ICON
  accountRemark.value = ''
  includeInNetWorth.value = investmentAccountType.value?.includeInNetWorthDefault ?? true
  accountFormError.value = ''
  showAccountModal.value = true
}

function openEditAccountModal(account: Account) {
  editingAccount.value = account
  accountName.value = account.name
  accountIcon.value = resolveInvestmentAccountIcon(account.icon)
  accountRemark.value = account.remark ?? ''
  includeInNetWorth.value = account.includeInNetWorth
  accountFormError.value = ''
  showAccountModal.value = true
}

function closeAccountModal(force = false) {
  if (isSavingAccount.value && !force) {
    return
  }
  showAccountModal.value = false
  editingAccount.value = null
  accountName.value = ''
  accountIcon.value = DEFAULT_INVESTMENT_ACCOUNT_ICON
  accountRemark.value = ''
  includeInNetWorth.value = true
  accountFormError.value = ''
}

function openDeleteModal(account: Account) {
  deletingTarget.value = {
    id: account.id,
    name: account.name,
  }
  deleteError.value = ''
  showDeleteModal.value = true
}

function closeDeleteModal(force = false) {
  if (isDeleting.value && !force) {
    return
  }
  showDeleteModal.value = false
  deletingTarget.value = null
  deleteError.value = ''
}

async function saveAccount() {
  if (isSavingAccount.value) {
    return
  }

  const currentUser = getStoredCurrentUser()
  const targetAccountType = investmentAccountType.value
  const trimmedName = accountName.value.trim()
  const trimmedRemark = accountRemark.value.trim()

  if (!currentUser) {
    accountFormError.value = '请先登录后再操作'
    return
  }
  if (!trimmedName) {
    accountFormError.value = '请输入账户名称'
    return
  }
  if (!targetAccountType) {
    accountFormError.value = '投资账户类型不存在'
    return
  }

  isSavingAccount.value = true
  accountFormError.value = ''

  try {
    const payload = {
      userId: currentUser.id,
      accountTypeId: targetAccountType.id,
      contactId: null,
      name: trimmedName,
      icon: accountIcon.value,
      currencyCode: editingAccount.value?.currencyCode || 'CNY',
      currentBalance: 0,
      includeInNetWorth: includeInNetWorth.value,
      status: 'active',
      remark: trimmedRemark || null,
    }

    if (editingAccount.value) {
      await updateAccount(editingAccount.value.id, payload)
      showFeedback('投资账户已更新', 'success')
    } else {
      await createAccount(payload)
      showFeedback('投资账户已新增', 'success')
    }
    closeAccountModal(true)
    await loadInvestmentAccounts()
  } catch (error) {
    const message = getErrorMessage(error, '投资账户保存失败')
    accountFormError.value = message
    showFeedback(message, 'error')
  } finally {
    isSavingAccount.value = false
  }
}

async function confirmDelete() {
  const target = deletingTarget.value
  if (!target) {
    return
  }

  isDeleting.value = true
  deleteError.value = ''

  try {
    await deleteAccount(target.id)
    closeDeleteModal(true)
    showFeedback('投资账户已删除', 'success')
    await loadInvestmentAccounts()
  } catch (error) {
    const message = getErrorMessage(error, '删除失败')
    deleteError.value = message
    showFeedback(message, 'error')
  } finally {
    isDeleting.value = false
  }
}

function formatMetricValue(value: number | null | undefined, isRate: boolean) {
  if (value === null || value === undefined) {
    return '--'
  }
  if (isRate) {
    return `${formatMetricAmount(value)}%`
  }
  return formatMetricAmount(value)
}

function formatMetricAmount(value: number, digits = 2) {
  return new Intl.NumberFormat('zh-CN', {
    minimumFractionDigits: digits,
    maximumFractionDigits: digits,
  }).format(value)
}

function formatCurrency(value: number) {
  return `¥${formatAmount(value)}`
}

function formatSignedCurrency(value: number) {
  const sign = value > 0 ? '+' : value < 0 ? '-' : ''
  return `${sign}¥${formatAmount(value)}`
}

// 基金当日净值是否待更新：优先用后端按交易日历与结算节奏算出的 quoteUpToDate
// （普通基金=今日净值，QDII 按 T-1 要求上一交易日净值）；字段缺失时回退本地日期比对。
function isFundQuoteStale(position: InvestmentPosition) {
  if (position.productType !== 'fund' || position.subscriptionStatus === 'pending') {
    return false
  }
  if (position.quoteUpToDate === true || position.quoteUpToDate === false) {
    return !position.quoteUpToDate
  }
  const quoteDate = position.quoteDate?.trim()
  return !quoteDate || quoteDate.slice(0, 10) !== formatTodayIsoDate()
}

function formatTodayIsoDate() {
  const now = new Date()
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`
}

function formatAccountDayProfit(card: InvestmentAccountCard) {
  if (card.dayProfit !== null && card.dayProfit !== undefined) {
    return formatSignedCurrency(card.dayProfit)
  }
  return card.hasStaleFundQuote ? '待更新' : '--'
}

function showFeedback(message: string, type: 'success' | 'error') {
  feedbackMessage.value = message
  feedbackType.value = type
  showFeedbackModal.value = true
}
</script>

<template>
  <section class="investment-account-list-page" aria-label="投资账户">
    <CommonFeedback
      v-model="showFeedbackModal"
      :message="feedbackMessage"
      :type="feedbackType"
    />

    <header class="investment-list-header">
      <PageHeader title="投资账户" back-to="/finance/accounts" back-label="返回账户管理">
        <template #right>
          <CommonHeaderActionButton
            :label="isManageMode ? '完成管理' : '管理投资账户'"
            @click="toggleManageMode"
          >
            <svg v-if="isManageMode" viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M20 6L9 17L4 12" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
            <svg v-else viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M12 15.2A3.2 3.2 0 1 0 12 8.8A3.2 3.2 0 0 0 12 15.2Z" stroke="currentColor" stroke-width="1.8" />
              <path d="M19.4 15A1.65 1.65 0 0 0 19.73 16.82L19.79 16.88A2 2 0 1 1 16.96 19.71L16.9 19.65A1.65 1.65 0 0 0 15.08 19.32A1.65 1.65 0 0 0 14.08 20.83V21A2 2 0 1 1 10.08 21V20.91A1.65 1.65 0 0 0 9 19.4A1.65 1.65 0 0 0 7.18 19.73L7.12 19.79A2 2 0 1 1 4.29 16.96L4.35 16.9A1.65 1.65 0 0 0 4.68 15.08A1.65 1.65 0 0 0 3.17 14.08H3A2 2 0 1 1 3 10.08H3.09A1.65 1.65 0 0 0 4.6 9A1.65 1.65 0 0 0 4.27 7.18L4.21 7.12A2 2 0 1 1 7.04 4.29L7.1 4.35A1.65 1.65 0 0 0 8.92 4.68H9A1.65 1.65 0 0 0 10 3.17V3A2 2 0 1 1 14 3V3.09A1.65 1.65 0 0 0 15 4.6A1.65 1.65 0 0 0 16.82 4.27L16.88 4.21A2 2 0 1 1 19.71 7.04L19.65 7.1A1.65 1.65 0 0 0 19.32 8.92V9A1.65 1.65 0 0 0 20.83 10H21A2 2 0 1 1 21 14H20.91A1.65 1.65 0 0 0 19.4 15Z" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </CommonHeaderActionButton>
        </template>
      </PageHeader>
    </header>

    <p v-if="pageError" class="investment-list-message investment-list-message-error">
      {{ pageError }}
    </p>
    <CommonLoading v-else-if="isLoading" />

    <template v-else>
      <section class="investment-list-summary-card" aria-label="投资总览">
        <div class="investment-list-summary-top">
          <div class="investment-list-summary-main">
            <p>投资总市值</p>
            <AmountText tag="strong" :value="formatAmount(summary.totalMarketValue)" />
            <span>同步于 {{ summary.lastSyncedAt ? new Date(summary.lastSyncedAt).toLocaleString('zh-CN') : '暂无' }}</span>
          </div>
          <div class="investment-list-summary-side">
            <span>今日盈亏</span>
            <AmountText tag="strong" class="investment-list-summary-profit" font-size="18px" :value="summaryDayProfitText" />
            <AmountText tag="span" class="investment-list-summary-rate" :value="summaryDayProfitRateText" />
          </div>
        </div>

        <div class="investment-list-metrics">
          <template v-for="metric in summaryMetrics" :key="metric.label">
            <div class="investment-list-metric-item">
              <span>{{ metric.label }}</span>
              <AmountText
                tag="strong"
                class="investment-list-metric-value"
                tone="auto"
                font-size="12px"
                :value="formatMetricValue(metric.value, metric.isRate)"
              />
            </div>
          </template>
        </div>
      </section>

      <section class="investment-account-list" aria-label="投资账户列表">
        <p v-if="investmentAccountCards.length === 0" class="investment-list-empty">
          请先在账户管理中新增投资账户
        </p>

        <article
          v-for="card in investmentAccountCards"
          v-else
          :key="card.accountId"
          :class="['investment-account-list-card', { 'is-manage-mode': isManageMode }]"
          :role="isManageMode ? undefined : 'button'"
          :tabindex="isManageMode ? -1 : 0"
          @click="openInvestmentAccountDetail(card.accountId)"
        >
          <div class="investment-account-list-card-top">
            <div class="investment-account-list-card-title">
              <AccountIcon
                :icon="card.account.icon"
                :account-type-code="card.account.accountTypeCode"
                :color="card.account.color"
                :name="card.name"
                :size="36"
              />
              <strong>{{ card.name }}</strong>
            </div>
            <div class="investment-account-list-card-side">
              <AmountText tag="strong" :value="formatCurrency(card.marketValue)" />
            </div>
          </div>

          <div class="investment-account-list-card-metrics">
            <span>股票 {{ card.stockCount }} 项</span>
            <span>基金 {{ card.fundCount }} 项</span>
          </div>

          <div class="investment-account-list-card-bottom">
            <div class="investment-account-list-card-profit">
              <div class="investment-account-list-card-profit-item">
                <span>今日盈亏</span>
                <AmountText
                  tag="strong"
                  class="investment-account-list-card-profit-value"
                  :value="formatAccountDayProfit(card)"
                  show-sign
                  show-unit
                />
              </div>
              <div class="investment-account-list-card-profit-item">
                <span>累计总收益</span>
                <AmountText
                  tag="strong"
                  class="investment-account-list-card-profit-value"
                  :value="formatSignedCurrency(card.totalProfit)"
                  show-sign
                  show-unit
                />
              </div>
            </div>
          </div>

          <div v-if="isManageMode" class="investment-account-list-card-actions">
            <button
              type="button"
              class="investment-card-action"
              @click.stop="openEditAccountModal(card.account)"
            >
              修改
            </button>
            <button
              type="button"
              class="investment-card-action is-danger"
              @click.stop="openDeleteModal(card.account)"
            >
              删除
            </button>
          </div>
        </article>
      </section>
    </template>

    <FloatingAddButton aria-label="新增投资账户" storage-key="investment-account-list-page" @click="openCreateAccountModal" />

    <CommonModal
      v-model="showAccountModal"
      :title="accountModalTitle"
      :close-on-overlay="!isSavingAccount"
      @close="closeAccountModal()"
    >
      <div class="investment-account-form">
        <CommonInput v-model="accountName" label="账户名称" placeholder="输入投资账户名称" />
        <CommonSelect v-model="accountIcon" label="账户图标" :options="allAccountIconOptions" />
        <CommonInput v-model="accountRemark" label="备注" placeholder="输入账户说明" />
        <CommonSwitch v-model="includeInNetWorth" label="是否计入总资产" />
        <p v-if="accountFormError" class="investment-account-form-error">
          {{ accountFormError }}
        </p>
      </div>

      <template #footer>
        <div class="investment-account-modal-actions">
          <CommonButton variant="secondary" :disabled="isSavingAccount" @click="closeAccountModal()">
            取消
          </CommonButton>
          <CommonButton variant="primary" :disabled="isSavingAccount" @click="saveAccount">
            {{ accountSubmitLabel }}
          </CommonButton>
        </div>
      </template>
    </CommonModal>

    <CommonModal
      v-model="showDeleteModal"
      title="删除投资账户"
      size="compact"
      :show-close="false"
      :close-on-overlay="false"
    >
      <p class="investment-account-delete-message">
        删除后该投资账户下的持仓与交易记录会一并移除，确认继续吗？
      </p>
      <p v-if="deleteError" class="investment-account-delete-error">
        {{ deleteError }}
      </p>

      <template #footer>
        <div class="investment-account-modal-actions">
          <CommonButton variant="secondary" :disabled="isDeleting" @click="closeDeleteModal()">
            取消
          </CommonButton>
          <CommonButton variant="primary" :disabled="isDeleting" @click="confirmDelete">
            {{ isDeleting ? '删除中...' : '确认删除' }}
          </CommonButton>
        </div>
      </template>
    </CommonModal>
  </section>
</template>

<style scoped lang="scss" src="./style.scss"></style>

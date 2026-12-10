<script setup lang="ts">
import { formatPercentageText } from '@/business/utils/percentage'
import { confirmAction } from '@/business/utils/confirm'

import MetricStrip from '@/business/components/MetricStrip.vue'
import PagePanel from '@/business/components/PagePanel.vue'

import DesktopRecordList from '@/business/components/DesktopRecordList.vue'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import {
  createSalaryAccountRecord,
  deleteSalaryAccountRecord,
  getSalaryAccountPage,
  saveSalaryAccountBalance,
  updateSalaryAccountRecord,
  type SalaryAccountPage,
  type SalaryAccountRecordItem,
} from '@/business/api/modules/finance'
import CommonButton from '@/business/components/common/CommonButton/index.vue'
import CommonFeedback from '@/business/components/common/CommonFeedback/index.vue'

import CommonInput from '@/business/components/common/CommonInput/index.vue'

import CommonModal from '@/business/components/common/CommonModal/index.vue'
import CommonSelect from '@/business/components/common/CommonSelect/index.vue'
import PageHeader from '@/business/components/common/PageHeader/index.vue'
import { getStoredCurrentUser } from '@/business/utils/current-user'
import {
  createRecentYearOptions,
  dateToMonthInput,
  formatSalaryCurrency,
  formatSalaryPercent,
  monthInputToDate,
  recordCanDelete,
  salaryAccountDisplayName,
} from '../salary-shared'
import { getErrorMessage } from '@/business/api/request'

const route = useRoute()
const pageData = ref<SalaryAccountPage | null>(null)
const isLoading = ref(true)
const isSaving = ref(false)
const pageError = ref('')
const formError = ref('')
const feedbackVisible = ref(false)
const feedbackMessage = ref('')
const feedbackType = ref<'success' | 'error'>('success')
const showBalanceModal = ref(false)
const showRecordModal = ref(false)
const editingRecord = ref<SalaryAccountRecordItem | null>(null)
const selectedYear = ref(String(new Date().getFullYear()))
let loadVersion = 0

const balanceForm = reactive({
  amount: '',
  note: '',
})

const recordForm = reactive({
  amount: '',
  recordMonth: `${new Date().getFullYear()}-01`,
  impactMode: '计入当前余额',
  note: '',
})

const yearOptions = createRecentYearOptions(5)
const impactModeOptions = [
  { label: '计入当前余额', value: '计入当前余额' },
  { label: '仅做备注展示', value: '仅做备注展示' },
]

const routeAccountType = computed(() =>
  String(route.params.accountType || 'social-security'),
)
const isCompactSummaryPage = computed(() =>
  ['social-security', 'medical', 'housing-fund'].includes(
    routeAccountType.value,
  ),
)
const pageTitle = computed(() =>
  salaryAccountDisplayName(routeAccountType.value),
)
const canDeleteRecord = computed(() => recordCanDelete(editingRecord.value))
const visibleMetrics = computed(() => pageData.value?.metrics ?? [])

onMounted(() => {
  void loadPage()
})

watch(
  () => route.params.accountType,
  () => {
    void loadPage()
  },
)

async function loadPage() {
  const version = ++loadVersion
  const currentUser = getStoredCurrentUser()
  if (!currentUser) {
    pageError.value = '请先登录后查看工资账户'
    isLoading.value = false
    return
  }

  isLoading.value = true
  pageError.value = ''

  try {
    const result = await getSalaryAccountPage(
      currentUser.id,
      routeAccountType.value,
      Number(selectedYear.value),
    )
    if (version !== loadVersion) return
    pageData.value = result
  } catch (error) {
    if (version !== loadVersion) return
    pageError.value = getErrorMessage(error, '工资账户加载失败')
    openFeedback(pageError.value, 'error')
  } finally {
    if (version === loadVersion) isLoading.value = false
  }
}

function changeYear(value: string) {
  selectedYear.value = value
  void loadPage()
}

function openBalanceModal() {
  if (!pageData.value) {
    return
  }
  balanceForm.amount = String(pageData.value?.currentBalance ?? 0)
  balanceForm.note = ''
  formError.value = ''
  showBalanceModal.value = true
}

function openRecordModal(record?: SalaryAccountRecordItem) {
  editingRecord.value = record ?? null
  recordForm.amount = record ? String(record.amountValue) : ''
  recordForm.recordMonth = record
    ? dateToMonthInput(record.monthKey)
    : `${selectedYear.value}-01`
  recordForm.impactMode = '计入当前余额'
  recordForm.note = record?.note ?? ''
  formError.value = ''
  showRecordModal.value = true
}

function closeBalanceModal() {
  if (isSaving.value) {
    return
  }
  showBalanceModal.value = false
  formError.value = ''
}

function closeRecordModal() {
  if (isSaving.value) {
    return
  }
  showRecordModal.value = false
  editingRecord.value = null
  formError.value = ''
}

async function submitBalance() {
  const currentUser = getStoredCurrentUser()
  if (!currentUser) {
    formError.value = '请先登录后保存账户总额'
    return
  }

  const amount = Number(balanceForm.amount)
  if (!Number.isFinite(amount) || amount < 0) {
    formError.value = '请输入正确的账户总额'
    return
  }

  isSaving.value = true
  formError.value = ''
  try {
    pageData.value = await saveSalaryAccountBalance(routeAccountType.value, {
      userId: currentUser.id,
      amount,
      year: Number(selectedYear.value),
      note: balanceForm.note.trim(),
    })
    showBalanceModal.value = false
    openFeedback('账户总额已更新', 'success')
  } catch (error) {
    formError.value = getErrorMessage(error, '账户总额保存失败')
  } finally {
    isSaving.value = false
  }
}

async function submitRecord() {
  const currentUser = getStoredCurrentUser()
  if (!currentUser) {
    formError.value = '请先登录后保存记录'
    return
  }

  const amount = Number(recordForm.amount)
  if (!Number.isFinite(amount) || amount < 0) {
    formError.value = '请输入正确的记录金额'
    return
  }
  if (!recordForm.recordMonth) {
    formError.value = '请选择发生月份'
    return
  }

  isSaving.value = true
  formError.value = ''
  try {
    const payload = {
      userId: currentUser.id,
      amount,
      recordMonth: monthInputToDate(recordForm.recordMonth),
      impactMode: recordForm.impactMode,
      note: recordForm.note.trim(),
    }
    pageData.value = editingRecord.value
      ? await updateSalaryAccountRecord(
          routeAccountType.value,
          editingRecord.value.id,
          payload,
        )
      : await createSalaryAccountRecord(routeAccountType.value, payload)
    showRecordModal.value = false
    openFeedback(editingRecord.value ? '记录已更新' : '记录已新增', 'success')
  } catch (error) {
    formError.value = getErrorMessage(error, '记录保存失败')
  } finally {
    isSaving.value = false
  }
}

async function removeRecord() {
  const currentUser = getStoredCurrentUser()
  if (!currentUser || !editingRecord.value || !canDeleteRecord.value) {
    return
  }
  if (!(await confirmAction('确认删除这条工资账户调账记录吗？删除后账户余额与相关统计会同步更新。'))) {
    return
  }

  isSaving.value = true
  formError.value = ''
  try {
    pageData.value = await deleteSalaryAccountRecord(
      routeAccountType.value,
      editingRecord.value.id,
      currentUser.id,
    )
    showRecordModal.value = false
    openFeedback('记录已删除', 'success')
  } catch (error) {
    formError.value = getErrorMessage(error, '记录删除失败')
  } finally {
    isSaving.value = false
  }
}

function handleRecordClick(record: SalaryAccountRecordItem) {
  if (!record.editable) {
    return
  }
  openRecordModal(record)
}

function openFeedback(message: string, type: 'success' | 'error') {
  feedbackMessage.value = message
  feedbackType.value = type
  feedbackVisible.value = true
}

function formatInterestSettlementDate(value?: string | null) {
  const matched = value?.match(/^(\d{4})-(\d{2})-(\d{2})$/)
  if (!matched) {
    return `${pageData.value?.forecast.forecastYear ?? ''} 年 7 月 1 日`
  }
  return `${matched[1]} 年 ${Number(matched[2])} 月 ${Number(matched[3])} 日`
}
</script>
<template>
  <section class="desktop-workspace stagger-in">
    <PageHeader :title="pageTitle">
      <template #right>
        <CommonSelect
          label="年份"
          aria-label="年份"
          :model-value="selectedYear"
          :options="yearOptions"
          @update:model-value="changeYear"
        />
        <el-button
          v-if="isCompactSummaryPage"
          :disabled="isLoading || !pageData"
          type="primary"
          @click="openBalanceModal"
        >
          调整账户总额
        </el-button>
      </template>
    </PageHeader>
    <el-alert
      v-if="pageError"
      :title="pageError"
      type="error"
      :closable="false"
      show-icon
    ></el-alert>
    <template v-if="pageData">
      <MetricStrip
        :items="[
          {
            label: '当前余额',
            value: formatSalaryCurrency(pageData.currentBalance),
          },
        ]"
      />
      <MetricStrip
        :items="
          visibleMetrics.map((metric) => ({
            label: metric.label,
            value: formatSalaryCurrency(metric.value),
          }))
        "
      />
      <div class="desktop-main-aside">
        <DesktopRecordList
          title="账户记录"
          search-placeholder="搜索月份或备注"
          searchable
          :search-keys="['monthLabel', 'note']"
          row-key="id"
          empty-title="暂无账户记录"
          empty-hint="账户的缴存与调账记录会在这里出现"
          :rows="pageData.records"
          :loading="isLoading"
        >
          <template #default="{ row }: { row: SalaryAccountRecordItem }">
            <article
              class="record-card salary-account-record-card"
              :class="{ 'is-locked': !row.editable }"
            >
              <div class="record-card-head">
                <div class="record-card-title">
                  <span>{{ row.monthLabel }}</span>
                </div>
                <div class="record-card-aside">
                  <el-tag size="small" effect="plain" type="info">
                    {{ row.amountLabel }}
                  </el-tag>
                </div>
              </div>
              <div class="salary-account-amount">
                <span class="salary-account-amount-label">记录金额</span>
                <strong>{{ formatSalaryCurrency(row.amountValue) }}</strong>
              </div>
              <p v-if="row.note" class="record-card-note">{{ row.note }}</p>
              <div class="record-card-foot">
                <el-button
                  link
                  type="primary"
                  :disabled="!row.editable || isSaving"
                  @click="handleRecordClick(row)"
                >
                  编辑
                </el-button>
              </div>
            </article>
          </template>
        </DesktopRecordList>
        <PagePanel title="缴纳明细">
          <el-descriptions :column="1" border>
            <el-descriptions-item
              v-for="item in pageData.details"
              :key="item.label"
              :label="item.label"
            >
              {{ formatSalaryCurrency(item.value) }}
              <p class="desktop-note">
                {{ formatPercentageText(item.description) }}
              </p>
            </el-descriptions-item>
          </el-descriptions>
        </PagePanel>
      </div>
      <PagePanel title="明年预测" v-if="pageData.forecast">
        <el-card class="pc-record-card salary-forecast-panel" shadow="never">
          <div class="salary-row">
            <div><p class="salary-row-label">预测缴费基数</p></div>
            <div class="salary-row-value">
              <strong>
                {{
                  formatSalaryCurrency(pageData.forecast.predictedMonthlyBase)
                }}
              </strong>
            </div>
          </div>
          <div class="pc-grid salary-forecast-grid">
            <div class="salary-forecast-item">
              <span>个人缴存</span>
              <strong>
                {{ formatSalaryCurrency(pageData.forecast.predictedPersonal) }}
              </strong>
            </div>
            <div class="salary-forecast-item">
              <span>单位缴存</span>
              <strong>
                {{ formatSalaryCurrency(pageData.forecast.predictedCompany) }}
              </strong>
            </div>
          </div>
          <div
            v-if="
              pageData.accountType === 'housing_fund' &&
              pageData.forecast.predictedInterest != null
            "
            class="salary-row salary-forecast-interest"
          >
            <div>
              <p class="salary-row-label">预测利息</p>
              <p class="salary-row-desc">
                {{
                  formatInterestSettlementDate(
                    pageData.forecast.interestSettlementDate,
                  )
                }}结息 · 年利率
                {{ formatSalaryPercent(pageData.forecast.interestAnnualRate) }}
              </p>
            </div>
            <div class="salary-row-value">
              <strong>
                {{ formatSalaryCurrency(pageData.forecast.predictedInterest) }}
              </strong>
            </div>
          </div>
        </el-card>
      </PagePanel>
    </template>
    <CommonModal
      v-model="showBalanceModal"
      title="修改账户总额"
      :close-on-overlay="!isSaving"
    >
      <div class="pc-grid salary-form-grid">
        <p class="salary-modal-note">
          保存后会按当前总额与目标总额的差额生成一条调账记录。
        </p>
        <CommonInput
          v-model="balanceForm.amount"
          label="账户总额"
          input-type="number"
          input-mode="decimal"
        />
        <CommonInput
          v-model="balanceForm.note"
          label="备注说明"
          placeholder="例如：手动校准账户总额"
        />
        <p v-if="formError" class="salary-error-text">{{ formError }}</p>
      </div>
      <template #footer>
        <div class="salary-modal-footer salary-balance-modal-footer">
          <CommonButton
            variant="secondary"
            :disabled="isSaving"
            @click="closeBalanceModal"
          >
            取消
          </CommonButton>
          <CommonButton :disabled="isSaving" @click="submitBalance">
            {{ isSaving ? '保存中...' : '确认修改' }}
          </CommonButton>
        </div>
      </template>
    </CommonModal>
    <CommonModal
      v-model="showRecordModal"
      title="新增 / 修改记录"
      :close-on-overlay="!isSaving"
    >
      <div class="pc-grid salary-form-grid">
        <p class="salary-modal-note">可补录历史入账，也可修改已有调账记录。</p>
        <CommonInput
          v-model="recordForm.amount"
          label="记录金额"
          input-type="number"
          input-mode="decimal"
        />
        <CommonInput
          v-model="recordForm.recordMonth"
          label="发生月份"
          input-type="month"
        />
        <CommonSelect
          v-model="recordForm.impactMode"
          label="影响方式"
          :options="impactModeOptions"
        />
        <CommonInput
          v-model="recordForm.note"
          label="备注说明"
          placeholder="例如：补录开户时结余"
        />
        <p v-if="formError" class="salary-error-text">{{ formError }}</p>
      </div>
      <template #footer>
        <div class="salary-modal-footer salary-record-modal-footer">
          <CommonButton
            v-if="canDeleteRecord"
            variant="secondary"
            class="salary-danger-action"
            :disabled="isSaving"
            @click="removeRecord"
          >
            删除记录
          </CommonButton>
          <CommonButton
            v-else
            variant="secondary"
            :disabled="isSaving"
            @click="closeRecordModal"
          >
            取消
          </CommonButton>
          <CommonButton :disabled="isSaving" @click="submitRecord">
            {{ isSaving ? '保存中...' : '保存记录' }}
          </CommonButton>
        </div>
      </template>
    </CommonModal>
    <CommonFeedback
      v-model="feedbackVisible"
      :message="feedbackMessage"
      :type="feedbackType"
    />
  </section>
</template>
<style scoped>
/* 账户记录卡片：月份标题 + 记录类型标签 + 金额大数字 */
.salary-account-amount {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.salary-account-amount-label {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.salary-account-amount strong {
  font-size: 24px;
  font-weight: 700;
  letter-spacing: -0.02em;
  font-variant-numeric: tabular-nums;
}

.salary-account-record-card.is-locked {
  opacity: 0.75;
}
</style>

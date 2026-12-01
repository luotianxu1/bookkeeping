<script setup lang="ts">
import { formatPercentage } from '@/business/utils/percentage'

import DesktopRecordList from '@/business/components/DesktopRecordList.vue'

import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import PageHeader from '@/business/components/common/PageHeader/index.vue'

import CommonButton from '@/business/components/common/CommonButton/index.vue'
import CommonInput from '@/business/components/common/CommonInput/index.vue'
import CommonModal from '@/business/components/common/CommonModal/index.vue'

import SegmentedControl from '@/business/components/common/SegmentedControl/index.vue'
import {
  getSavingsGoals,
  createSavingsGoal,
  updateSavingsGoal,
  deleteSavingsGoal,
  addSavingsGoalEntry,
  type SavingsGoal,
  type SavingsGoalEntry,
} from '@/business/api/modules/finance'
import { getErrorMessage } from '@/business/api/request'
import { useAsyncSection } from '@/business/composables/useAsyncSection'
import { useIdempotentSubmit } from '@/business/composables/useIdempotentSubmit'
import { useVisibilityPolling } from '@/business/composables/useVisibilityPolling'

const router = useRouter()
const goals = ref<SavingsGoal[]>([])
const selectedFilter = ref('all')
const filters = [
  { value: 'all', label: '全部' },
  { value: 'saving', label: '储蓄中' },
  { value: 'completed', label: '已达成' },
]
const visibleGoals = computed(() =>
  goals.value.filter(
    (goal) =>
      selectedFilter.value === 'all' ||
      (selectedFilter.value === 'completed'
        ? goal.status === 'completed'
        : goal.status !== 'completed'),
  ),
)
const list = useAsyncSection(
  getSavingsGoals,
  (value) => {
    goals.value = value
  },
  '储蓄目标加载失败',
)
onMounted(() => {
  void list.run()
})
useVisibilityPolling(() => list.run(), 60_000)

const showForm = ref(false),
  showDelete = ref(false),
  saving = ref(false),
  deleting = ref(false)
const editing = ref<SavingsGoal | null>(null),
  deletingGoal = ref<SavingsGoal | null>(null)
const name = ref(''),
  amount = ref(''),
  targetDate = ref(''),
  remark = ref('')
const formError = ref(''),
  deleteError = ref('')
const submission = useIdempotentSubmit()
const canSave = computed(() => !saving.value)
const formOpen = computed({
  get: () => showForm.value,
  set: (value) => {
    if (!saving.value) showForm.value = value
  },
})
const deleteOpen = computed({
  get: () => showDelete.value,
  set: (value) => {
    if (!deleting.value) showDelete.value = value
  },
})
const showEntry = ref(false),
  entrySaving = ref(false)
const entryGoal = ref<SavingsGoal | null>(null),
  entryType = ref<SavingsGoalEntry['type']>('deposit')
const entryAmount = ref(''),
  entryDate = ref(''),
  entryRemark = ref(''),
  entryError = ref('')
const entrySubmission = useIdempotentSubmit()
const entryOpen = computed({
  get: () => showEntry.value,
  set: (value) => {
    if (!entrySaving.value) showEntry.value = value
  },
})
const entryTitle = computed(() =>
  entryType.value === 'deposit' ? '存入' : '取出',
)
function openEntry(goal: SavingsGoal, type: SavingsGoalEntry['type']) {
  entryGoal.value = goal
  entryType.value = type
  entryAmount.value = ''
  entryDate.value = goal.asOfDate
  entryRemark.value = ''
  entryError.value = ''
  entrySubmission.reset()
  showEntry.value = true
}
async function saveEntry() {
  if (!entryGoal.value || entrySaving.value) return
  entryError.value = ''
  if (
    !/^\d{1,16}(\.\d{1,2})?$/.test(entryAmount.value.trim()) ||
    Number(entryAmount.value) <= 0
  ) {
    entryError.value = '请输入大于0且最多两位小数的金额'
    return
  }
  if (
    entryType.value === 'withdrawal' &&
    Number(entryAmount.value) > entryGoal.value.currentAmount
  ) {
    entryError.value = '取出金额不能超过该目标已存金额'
    return
  }
  if (!/^\d{4}-\d{2}-\d{2}$/.test(entryDate.value)) {
    entryError.value = '请选择有效日期'
    return
  }
  if (entryRemark.value.length > 500) {
    entryError.value = '备注最多500字'
    return
  }
  entrySaving.value = true
  try {
    await addSavingsGoalEntry(
      entryGoal.value.id,
      entrySubmission.withRequestId({
        type: entryType.value,
        amount: Number(entryAmount.value),
        occurredOn: entryDate.value,
        remark: entryRemark.value.trim() || null,
      }),
    )
    entrySubmission.reset()
    showEntry.value = false
    await list.run()
  } catch (cause) {
    entryError.value = getErrorMessage(cause, '记录保存失败')
  } finally {
    entrySaving.value = false
  }
}
function openHistory(goal: SavingsGoal) {
  void router.push({ name: 'finance-savings-goal-entries', params: { id: goal.id } })
}

function money(value: number | null, currency: string) {
  if (value === null) return '--'
  try {
    return new Intl.NumberFormat('zh-CN', {
      style: 'currency',
      currency,
      minimumFractionDigits: 2,
    }).format(value)
  } catch {
    return `${currency} ${Number(value).toFixed(2)}`
  }
}
function statusText(goal: SavingsGoal) {
  return { saving: '储蓄中', completed: '已达成', overdue: '已逾期' }[
    goal.status
  ]
}
function openForm(goal: SavingsGoal | null = null) {
  editing.value = goal
  name.value = goal?.name ?? ''
  amount.value = goal ? String(goal.targetAmount) : ''
  targetDate.value = goal?.targetDate ?? ''
  remark.value = goal?.remark ?? ''
  formError.value = ''
  submission.reset()
  showForm.value = true
}
async function save() {
  if (saving.value) return
  formError.value = ''
  if (!name.value.trim() || name.value.trim().length > 80) {
    formError.value = '请输入不超过80字的目标名称'
    return
  }
  if (
    !/^\d{1,16}(\.\d{1,2})?$/.test(amount.value.trim()) ||
    Number(amount.value) <= 0
  ) {
    formError.value = '请输入大于0且最多两位小数的目标金额'
    return
  }
  if (targetDate.value && !/^\d{4}-\d{2}-\d{2}$/.test(targetDate.value)) {
    formError.value = '请选择有效截止日期'
    return
  }
  if (remark.value.length > 500) {
    formError.value = '备注最多500字'
    return
  }
  const payload = {
    name: name.value.trim(),
    targetAmount: Number(amount.value),
    targetDate: targetDate.value || null,
    remark: remark.value.trim() || null,
  }
  saving.value = true
  try {
    if (editing.value) await updateSavingsGoal(editing.value.id, payload)
    else await createSavingsGoal(submission.withRequestId(payload))
    submission.reset()
    showForm.value = false
    await list.run()
  } catch (cause) {
    formError.value = getErrorMessage(cause, '目标保存失败')
  } finally {
    saving.value = false
  }
}
function openDelete(goal: SavingsGoal) {
  deletingGoal.value = goal
  deleteError.value = ''
  showDelete.value = true
}
async function remove() {
  if (!deletingGoal.value || deleting.value) return
  deleting.value = true
  deleteError.value = ''
  try {
    await deleteSavingsGoal(deletingGoal.value.id)
    showDelete.value = false
    await list.run()
  } catch (cause) {
    deleteError.value = getErrorMessage(cause, '目标删除失败')
  } finally {
    deleting.value = false
  }
}

function progressPercent(goal: SavingsGoal) {
  return Math.min(100, Math.max(0, Number(goal.progressPercent) || 0))
}

function isNearComplete(goal: SavingsGoal) {
  return goal.status === 'saving' && progressPercent(goal) >= 80
}

function daysUntil(dateStr: string | null) {
  if (!dateStr) return null
  const target = new Date(`${dateStr}T00:00:00`)
  if (Number.isNaN(target.getTime())) return null
  const today = new Date()
  today.setHours(0, 0, 0, 0)
  return Math.round((target.getTime() - today.getTime()) / 86_400_000)
}

function deadlineText(goal: SavingsGoal) {
  if (goal.status === 'overdue') return '已逾期'
  if (goal.status === 'completed') return null
  const days = daysUntil(goal.targetDate)
  if (days === null) return null
  if (days <= 0) return '今日截止'
  return `剩 ${days} 天`
}

function deadlineTone(goal: SavingsGoal) {
  const days = daysUntil(goal.targetDate)
  return goal.status === 'overdue' || (days !== null && days <= 7)
    ? 'danger'
    : 'info'
}

function statusTagType(goal: SavingsGoal) {
  return goal.status === 'completed'
    ? 'success'
    : goal.status === 'overdue'
      ? 'danger'
      : 'primary'
}

function progressColor(goal: SavingsGoal) {
  if (goal.status === 'overdue') return 'var(--el-color-danger)'
  if (goal.status === 'completed') return 'var(--el-color-success)'
  return undefined
}

type DesktopRow = (typeof visibleGoals.value)[number]
</script>
<template>
  <section class="desktop-workspace desktop-list-workspace stagger-in">
    <PageHeader title="储蓄目标">
      <template #right>
        <el-button
          type="primary"
          :disabled="!list.ready.value || !!list.error.value"
          @click="openForm()"
        >
          新增储蓄目标
        </el-button>
      </template>
    </PageHeader>
    <el-alert
      v-if="list.error.value"
      :title="list.error.value"
      type="error"
      :closable="false"
      show-icon
    />
    <DesktopRecordList
      title="储蓄计划"
      searchable
      search-placeholder="目标名称 / 账户"
      :rows="visibleGoals"
      :loading="list.loading.value"
      :search-keys="['name', 'accountName']"
      row-key="id"
      empty-title="还没有储蓄目标"
      empty-hint="点击上方按钮新增第一个储蓄目标"
    >
      <template #toolbar>
        <SegmentedControl
          v-model="selectedFilter"
          :options="filters"
          label="储蓄目标状态"
        />
      </template>
      <template #default="{ row }: { row: DesktopRow }">
        <article
          class="record-card goal-card"
          :class="{
            'goal-card--near': isNearComplete(row),
            'goal-card--completed': row.status === 'completed',
            'goal-card--overdue': row.status === 'overdue',
          }"
        >
          <div class="record-card-head">
            <div class="record-card-title">
              <span>{{ row.name }}</span>
            </div>
            <div class="record-card-aside">
              <span
                v-if="deadlineText(row)"
                class="goal-deadline"
                :class="`goal-deadline--${deadlineTone(row)}`"
              >
                {{ deadlineText(row) }}
              </span>
              <el-tag size="small" effect="plain" :type="statusTagType(row)">
                {{ statusText(row) }}
              </el-tag>
            </div>
          </div>
          <div class="goal-amount">
            <span class="goal-amount-current">
              {{ money(row.currentAmount, row.currencyCode) }}
            </span>
            <span class="goal-amount-target">
              / {{ money(row.targetAmount, row.currencyCode) }}
            </span>
            <span class="goal-amount-percent">
              {{ formatPercentage(row.progressPercent) }}
            </span>
          </div>
          <el-progress
            class="goal-progress"
            :percentage="progressPercent(row)"
            :stroke-width="8"
            :show-text="false"
            :color="progressColor(row)"
          />
          <div class="record-card-body goal-meta">
            <div>
              <dt>币种</dt>
              <dd>{{ row.currencyCode }}</dd>
            </div>
            <div v-if="row.status !== 'completed' && row.remainingAmount > 0">
              <dt>还差</dt>
              <dd>{{ money(row.remainingAmount, row.currencyCode) }}</dd>
            </div>
            <div
              v-if="row.status !== 'completed' && row.monthlyNeeded !== null"
            >
              <dt>每月建议</dt>
              <dd>{{ money(row.monthlyNeeded, row.currencyCode) }}</dd>
            </div>
            <div v-if="row.remark">
              <dt>备注</dt>
              <dd>{{ row.remark }}</dd>
            </div>
          </div>
          <div class="record-card-foot">
            <el-button link type="primary" @click="openEntry(row, 'deposit')">
              存入
            </el-button>
            <el-button
              link
              type="primary"
              :disabled="row.currentAmount <= 0"
              @click="openEntry(row, 'withdrawal')"
            >
              取出
            </el-button>
            <el-button link type="primary" @click="openHistory(row)">
              存取记录
            </el-button>
            <el-button link type="primary" @click="openForm(row)">
              编辑
            </el-button>
            <el-button link type="danger" @click="openDelete(row)">
              删除
            </el-button>
          </div>
        </article>
      </template>
    </DesktopRecordList>
    <CommonModal
      v-model="formOpen"
      :title="editing ? '修改储蓄目标' : '新增储蓄目标'"
      :close-on-overlay="!saving"
      :show-close="!saving"
    >
      <el-form
        id="savings-form"
        class="savings-form"
        @submit.prevent="save"
        label-position="top"
      >
        <CommonInput
          v-model="name"
          label="目标名称"
          placeholder="例如：应急金、买车"
          :disabled="saving"
        />
        <p class="hint">
          储蓄目标仅作记录，不关联账户、不影响账户余额。收入可计入目标，支出可选择扣减目标。
        </p>
        <CommonInput
          v-model="amount"
          :label="`目标金额${editing ? `（${editing.currencyCode}）` : ''}`"
          input-mode="decimal"
          placeholder="请输入目标金额"
          :disabled="saving"
        />
        <CommonInput
          v-model="targetDate"
          label="截止日期（可选）"
          input-type="date"
          :disabled="saving"
        />
        <p class="hint">每月建议金额按本月至截止月份（含首尾）均摊剩余金额。</p>
        <CommonInput
          v-model="remark"
          label="备注（可选）"
          placeholder="记录你的储蓄计划"
          :disabled="saving"
        />
        <p v-if="formError" class="error" role="alert">{{ formError }}</p>
      </el-form>
      <template #footer>
        <div class="pc-toolbar modal-actions">
          <CommonButton
            variant="secondary"
            :disabled="saving"
            @click="showForm = false"
          >
            取消
          </CommonButton>
          <CommonButton type="submit" form="savings-form" :disabled="!canSave">
            {{ saving ? '保存中…' : '保存' }}
          </CommonButton>
        </div>
      </template>
    </CommonModal>
    <CommonModal
      v-model="deleteOpen"
      title="删除储蓄目标"
      :show-close="!deleting"
      :close-on-overlay="!deleting"
      size="compact"
    >
      <div class="pc-form-grid savings-form">
        <p>
          确认删除“{{ deletingGoal?.name }}”及其全部存取记录？账户及余额不受影响。
        </p>
        <p v-if="deleteError" class="error" role="alert">{{ deleteError }}</p>
      </div>
      <template #footer>
        <div class="pc-toolbar modal-actions">
          <CommonButton
            variant="secondary"
            :disabled="deleting"
            @click="showDelete = false"
          >
            取消
          </CommonButton>
          <CommonButton :disabled="deleting" @click="remove">
            {{ deleting ? '删除中…' : '确认删除' }}
          </CommonButton>
        </div>
      </template>
    </CommonModal>
    <CommonModal
      v-model="entryOpen"
      :title="`${entryTitle} · ${entryGoal?.name ?? ''}`"
      :close-on-overlay="!entrySaving"
      :show-close="!entrySaving"
      size="compact"
    >
      <el-form
        id="savings-entry-form"
        class="savings-form"
        @submit.prevent="saveEntry"
        label-position="top"
      >
        <p v-if="entryGoal" class="hint">
          当前已存
          {{ money(entryGoal.currentAmount, entryGoal.currencyCode) }}。存取记录仅跟踪目标进度，不影响账户余额。
        </p>
        <CommonInput
          v-model="entryAmount"
          :label="`${entryTitle}金额（${entryGoal?.currencyCode ?? ''}）`"
          input-mode="decimal"
          placeholder="请输入金额"
          :disabled="entrySaving"
        />
        <CommonInput
          v-model="entryDate"
          label="记录日期"
          input-type="date"
          :disabled="entrySaving"
        />
        <CommonInput
          v-model="entryRemark"
          label="备注（可选）"
          placeholder="例如：本月储蓄"
          :disabled="entrySaving"
        />
        <p v-if="entryError" class="error" role="alert">{{ entryError }}</p>
      </el-form>
      <template #footer>
        <div class="pc-toolbar modal-actions">
          <CommonButton
            variant="secondary"
            :disabled="entrySaving"
            @click="showEntry = false"
          >
            取消
          </CommonButton>
          <CommonButton
            type="submit"
            form="savings-entry-form"
            :disabled="entrySaving"
          >
            {{ entrySaving ? '保存中…' : '确认记录' }}
          </CommonButton>
        </div>
      </template>
    </CommonModal>
  </section>
</template>

<style scoped>
/* 接近达成的目标：暖色渐变高亮，鼓励用户冲刺。 */
.goal-card--near {
  background: linear-gradient(
    150deg,
    var(--el-color-warning-light-9),
    var(--el-bg-color) 55%
  );
  border-color: var(--el-color-warning-light-5);
}
.goal-card--completed {
  background: linear-gradient(
    150deg,
    var(--el-color-success-light-9),
    var(--el-bg-color) 55%
  );
  border-color: var(--el-color-success-light-5);
}
.goal-card--overdue {
  border-color: var(--el-color-danger-light-5);
}
.goal-deadline {
  font-size: 12px;
  line-height: 1;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.goal-deadline--danger {
  font-weight: 600;
  color: var(--el-color-danger);
}
.goal-deadline--info {
  color: var(--el-text-color-secondary);
}
.goal-amount {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 6px;
}
.goal-amount-current {
  font-size: 22px;
  font-weight: 600;
  letter-spacing: -0.01em;
  font-variant-numeric: tabular-nums;
}
.goal-amount-target {
  font-size: 13px;
  color: var(--el-text-color-secondary);
  font-variant-numeric: tabular-nums;
}
.goal-amount-percent {
  margin-left: auto;
  font-size: 13px;
  font-weight: 600;
  color: var(--el-color-primary);
  font-variant-numeric: tabular-nums;
}
.goal-progress {
  margin-top: -2px;
}
.goal-meta {
  margin-top: 2px;
}
</style>

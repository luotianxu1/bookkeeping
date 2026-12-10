<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import {
  createSalaryMonthRecord,
  deleteSalaryMonthRecord,
  getSalaryMonthPage,
  updateSalaryMonthRecord,
  type SalaryMonthPage,
  type SalaryMonthRecordItem,
} from '@/api/modules/finance'
import CommonButton from '@/components/common/CommonButton/index.vue'
import CommonConfirmSheet from '@/components/common/CommonConfirmSheet/index.vue'
import CommonFeedback from '@/components/common/CommonFeedback/index.vue'
import CommonInput from '@/components/common/CommonInput/index.vue'
import CommonLoading from '@/components/common/CommonLoading/index.vue'
import CommonModal from '@/components/common/CommonModal/index.vue'
import CommonSelect from '@/components/common/CommonSelect/index.vue'
import PageHeader from '@/components/common/PageHeader/index.vue'
import { getStoredCurrentUser } from '@/utils/current-user'
import { createRecentYearOptions, dateToMonthInput, formatSalaryCurrency, monthInputToDate } from '../salary-shared'
import { getErrorMessage } from '@/api/request'

const pageData = ref<SalaryMonthPage | null>(null)
const isLoading = ref(true)
const isSaving = ref(false)
const pageError = ref('')
const formError = ref('')
const feedbackVisible = ref(false)
const feedbackMessage = ref('')
const feedbackType = ref<'success' | 'error'>('success')
const showRecordModal = ref(false)
const editingRecord = ref<SalaryMonthRecordItem | null>(null)
const showDeleteConfirm = ref(false)
const deleteError = ref('')
const selectedYear = ref(String(new Date().getFullYear()))

const recordForm = reactive({
  grossSalary: '',
  salaryMonth: `${new Date().getFullYear()}-01`,
  note: '',
})

const yearOptions = createRecentYearOptions(5)
const canDeleteRecord = computed(() => Boolean(editingRecord.value))
const visibleMetrics = computed(() =>
  pageData.value?.metrics.filter((metric) => metric.label !== '已补录税前') ?? []
)

onMounted(() => {
  void loadPage()
})

async function loadPage() {
  const currentUser = getStoredCurrentUser()
  if (!currentUser) {
    pageError.value = '请先登录后查看工资明细'
    isLoading.value = false
    return
  }

  isLoading.value = true
  pageError.value = ''

  try {
    pageData.value = await getSalaryMonthPage(currentUser.id, Number(selectedYear.value))
  } catch (error) {
    pageError.value = getErrorMessage(error, '工资明细加载失败')
    openFeedback(pageError.value, 'error')
  } finally {
    isLoading.value = false
  }
}

function changeYear(value: string) {
  selectedYear.value = value
  void loadPage()
}

function openRecordModal(record?: SalaryMonthRecordItem) {
  editingRecord.value = record ?? null
  recordForm.grossSalary = record ? String(record.grossSalary) : ''
  recordForm.salaryMonth = record ? dateToMonthInput(record.monthKey) : `${selectedYear.value}-01`
  recordForm.note = record?.note ?? ''
  formError.value = ''
  showRecordModal.value = true
}

function closeRecordModal() {
  if (isSaving.value) {
    return
  }
  showRecordModal.value = false
  editingRecord.value = null
  formError.value = ''
}

async function submitRecord() {
  const currentUser = getStoredCurrentUser()
  if (!currentUser) {
    formError.value = '请先登录后保存工资记录'
    return
  }

  const grossSalary = Number(recordForm.grossSalary)
  if (!Number.isFinite(grossSalary) || grossSalary < 0) {
    formError.value = '请输入正确的税前工资'
    return
  }
  if (!recordForm.salaryMonth) {
    formError.value = '请选择工资月份'
    return
  }

  isSaving.value = true
  formError.value = ''
  try {
    const payload = {
      userId: currentUser.id,
      salaryMonth: monthInputToDate(recordForm.salaryMonth),
      grossSalary,
      note: recordForm.note.trim(),
    }
    pageData.value = editingRecord.value
      ? await updateSalaryMonthRecord(editingRecord.value.id, payload)
      : await createSalaryMonthRecord(payload)
    showRecordModal.value = false
    openFeedback(editingRecord.value ? '工资记录已更新' : '工资记录已新增', 'success')
  } catch (error) {
    formError.value = getErrorMessage(error, '工资记录保存失败')
  } finally {
    isSaving.value = false
  }
}

function requestDeleteRecord() {
  if (!editingRecord.value || isSaving.value) {
    return
  }
  deleteError.value = ''
  showDeleteConfirm.value = true
}

function closeDeleteConfirm() {
  if (isSaving.value) {
    return
  }
  showDeleteConfirm.value = false
  deleteError.value = ''
}

async function removeRecord() {
  const currentUser = getStoredCurrentUser()
  const record = editingRecord.value
  if (!currentUser || !record) {
    return
  }

  isSaving.value = true
  deleteError.value = ''
  try {
    pageData.value = await deleteSalaryMonthRecord(record.id, currentUser.id)
    showDeleteConfirm.value = false
    showRecordModal.value = false
    openFeedback('工资记录已删除', 'success')
  } catch (error) {
    deleteError.value = getErrorMessage(error, '工资记录删除失败')
  } finally {
    isSaving.value = false
  }
}

function openFeedback(message: string, type: 'success' | 'error') {
  feedbackMessage.value = message
  feedbackType.value = type
  feedbackVisible.value = true
}
</script>

<template>
  <section class="salary-page" aria-label="工资明细">
    <PageHeader title="工资明细" back-to="/finance/salary" :prefer-back-to="true">
      <CommonSelect
        class="salary-year-select"
        label=""
        :model-value="selectedYear"
        :options="yearOptions"
        @update:model-value="changeYear"
      />
    </PageHeader>

    <p v-if="pageError" class="salary-error-text">{{ pageError }}</p>

    <div v-else-if="isLoading" class="salary-loading-wrap">
      <CommonLoading text="工资明细加载中..." />
    </div>

    <template v-else-if="pageData">
      <section class="salary-summary-card">
        <div class="salary-summary-head">
          <p class="salary-summary-eyebrow">{{ pageData.year }} 年工资明细</p>
          <div class="salary-summary-main">
            <div class="salary-summary-main-top">
              <strong>{{ formatSalaryCurrency(pageData.recordedGrossIncome) }}</strong>
            </div>
          </div>
        </div>

        <div class="salary-metric-grid">
          <article v-for="metric in visibleMetrics" :key="metric.label" class="salary-metric-card">
            <span>{{ metric.label }}</span>
            <strong>{{ formatSalaryCurrency(metric.value) }}</strong>
          </article>
        </div>
      </section>

      <section class="salary-card">
        <div class="salary-card-head">
          <strong>记录维护</strong>
        </div>
        <div class="salary-maintain-panel">
          <div class="salary-row">
            <div>
              <p class="salary-row-label">月度工资记录</p>
              <p class="salary-row-desc">设置月薪后会在发薪日自动入账，已补录月份优先按实际税前工资参与工资测算。</p>
            </div>
            <div class="salary-row-value">
              <strong>{{ pageData.records.length }}</strong>
            </div>
          </div>
        </div>
        <div class="salary-action-grid">
          <CommonButton @click="openRecordModal()">新增工资记录</CommonButton>
        </div>
      </section>

      <section class="salary-card">
        <div class="salary-card-head">
          <strong>工资记录</strong>
        </div>
        <div class="salary-record-list">
          <article
            v-for="record in pageData.records"
            :key="record.id"
            class="salary-record-card"
            @click="openRecordModal(record)"
          >
            <div class="salary-record-top">
              <div>
                <p class="salary-record-title">{{ record.monthLabel }}</p>
                <p class="salary-linked-note">{{ record.note || '无备注' }}</p>
              </div>
              <div class="salary-record-amount">
                <strong>{{ formatSalaryCurrency(record.grossSalary) }}</strong>
                <span>点击修改</span>
              </div>
            </div>
          </article>
        </div>
      </section>
    </template>

    <CommonModal v-model="showRecordModal" title="新增 / 修改工资" :close-on-overlay="!isSaving">
      <div class="salary-form-grid">
        <p class="salary-modal-note">可补录历史工资，也可修改已录入月份的税前工资。</p>
        <CommonInput v-model="recordForm.grossSalary" label="税前工资" input-type="number" input-mode="decimal" />
        <CommonInput v-model="recordForm.salaryMonth" label="工资月份" input-type="month" />
        <CommonInput v-model="recordForm.note" label="备注说明" placeholder="例如：补录实际发薪" />
        <p v-if="formError" class="salary-error-text">{{ formError }}</p>
      </div>
      <template #footer>
        <div class="salary-modal-footer salary-record-modal-footer">
          <CommonButton
            v-if="canDeleteRecord"
            variant="secondary"
            class="salary-danger-action"
            :disabled="isSaving"
            @click="requestDeleteRecord"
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
          <CommonButton :disabled="isSaving" @click="submitRecord">{{ isSaving ? '保存中...' : '保存记录' }}</CommonButton>
        </div>
      </template>
    </CommonModal>

    <CommonFeedback v-model="feedbackVisible" :message="feedbackMessage" :type="feedbackType" />

    <CommonConfirmSheet
      :model-value="showDeleteConfirm"
      title="删除工资记录"
      message="确认删除这条工资记录吗？删除后相关工资统计会同步更新。"
      confirm-text="确认删除"
      :loading="isSaving"
      :error="deleteError"
      @update:model-value="closeDeleteConfirm"
      @confirm="removeRecord"
    />
  </section>
</template>

<style scoped lang="scss" src="./style.scss"></style>

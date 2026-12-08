<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import CommonLoading from '@/components/common/CommonLoading/index.vue'
import MonthPicker from '@/components/common/MonthPicker/index.vue'
import PageHeader from '@/components/common/PageHeader/index.vue'
import SegmentedControl from '@/components/common/SegmentedControl/index.vue'
import YearPicker from '@/components/common/YearPicker/index.vue'
import {
  getPhotographyOrderOverview,
  getPhotographyOrders,
  type PhotographyOrder,
  type PhotographyOrderOverview,
  type PhotographyOrderOverviewBucket,
  type PhotographyOrderOverviewView,
} from '@/api/modules/tool'
import { getStoredCurrentUser } from '@/utils/current-user'
import { getErrorMessage } from '@/api/request'
import {
  amountTextClass,
  formatCurrency,
  formatDateLabel,
  isBucketWeekend,
  netProfitClass,
  typeAccent,
} from '../PhotographyOrdersPage/photographyOrderFormat'
import { formatLunarLabel } from '../PhotographyOrdersPage/lunarCalendar'

/* 总览页所有金额统一保留整数显示 */
function formatAmount(value: number | string | null | undefined) {
  return formatCurrency(value, { integer: true })
}
import PhotographyOrderCard from '../PhotographyOrdersPage/PhotographyOrderCard.vue'
import { useOverviewCharts } from './useOverviewCharts'

const route = useRoute()
const router = useRouter()

const viewOptions = [
  { label: '月视图', value: 'calendar', icon: 'calendar-day' },
  { label: '年视图', value: 'month', icon: 'calendar-month' },
  { label: '总览', value: 'year', icon: 'calendar-year' },
] as const

const weekdayLabels = ['一', '二', '三', '四', '五', '六', '日']

const viewMode = ref<PhotographyOrderOverviewView>(resolveInitialView())
const calendarMonth = ref(resolveInitialMonth())
const calendarSelectedDate = ref<string | null>(resolveInitialDate())
const monthYear = ref(resolveInitialYear())
const yearWindowEnd = ref(resolveInitialYear())

const overview = ref<PhotographyOrderOverview | null>(null)
const calendarBuckets = ref<PhotographyOrderOverviewBucket[]>([])
const calendarOrders = ref<PhotographyOrder[]>([])
const calendarActiveDate = ref<string | null>(resolveInitialDate())
const isLoading = ref(true)
const pageError = ref('')
const expandedOrderId = ref<number | null>(null)

let requestSerial = 0

const summary = computed(() => overview.value?.summary ?? null)
// 顶部卡净利润与订单页同口径：非取消订单订金+尾款 + 取消单已收订金 - 关联成本（与到账状态无关）
// 成本为全部摄影成本（含未关联订单的支出，如设备采购）
const orderNetProfitValue = computed(() => {
  const value = summary.value?.orderNetProfit
  return value == null ? Number(summary.value?.netProfit ?? 0) : Number(value)
})
const orderCostValue = computed(() => Number(summary.value?.totalCostAmount ?? 0))
const scopeLabel = computed(() => {
  if (viewMode.value === 'calendar') return '本月'
  if (viewMode.value === 'month') return '全年'
  return '近5年'
})
const heroAccents = ['brand', 'blue', 'green'] as const
const heroTypeStats = computed(() => typeStats.value
  .filter((item) => Number(item.orderCount ?? 0) > 0)
  .sort((left, right) => Number(right.orderCount ?? 0) - Number(left.orderCount ?? 0))
  .map((item, index) => ({
    ...item,
    accent: heroAccents[index % heroAccents.length],
  })))
const orders = computed(() => (viewMode.value === 'calendar' ? calendarOrders.value : overview.value?.orders ?? []))
const trendPoints = computed(() => overview.value?.trendPoints ?? [])
const typeStats = computed(() => overview.value?.typeStats ?? [])
const buckets = computed(() => (viewMode.value === 'calendar' ? calendarBuckets.value : overview.value?.buckets ?? []))
const selectedCalendarDate = computed(() => (
  viewMode.value === 'calendar'
    ? calendarActiveDate.value
    : overview.value?.selectedValue ?? calendarSelectedDate.value ?? null
))
const showCalendarOrders = computed(() => viewMode.value === 'calendar' && orders.value.length > 0)

const periodTitle = computed(() => {
  if (!overview.value) return '订单列表'
  if (viewMode.value === 'calendar') {
    return selectedCalendarDate.value ? `${formatDateLabel(selectedCalendarDate.value)}订单列表` : '当天订单列表'
  }
  if (viewMode.value === 'month') {
    return `${overview.value.selectedValue}年订单列表`
  }
  return `${overview.value.selectedValue}订单列表`
})

const bucketSectionTitle = computed(() => {
  if (viewMode.value === 'calendar') return '拍摄日历'
  if (viewMode.value === 'month') return '全年月份概览'
  return '近5年年份概览'
})

const trendSeriesName = computed(() => {
  if (viewMode.value === 'calendar') return '当天总金额'
  if (viewMode.value === 'month') return '当月总金额'
  return '当年总金额'
})

const lineHasData = computed(() => trendPoints.value.some((item) => Number(item.contractAmount) > 0 || Number(item.orderCount) > 0))
const pieHasData = computed(() => typeStats.value.some((item) => Number(item.contractAmount) > 0))

const legendItems = computed(() => {
  const total = typeStats.value.reduce((sum, item) => sum + Number(item.contractAmount ?? 0), 0)
  return typeStats.value.map((item) => ({
    ...item,
    share: total > 0 ? Math.round((Number(item.contractAmount ?? 0) / total) * 100) : 0,
  }))
})

const panelSummary = computed(() => {
  let count = 0
  let profit = 0
  for (const bucket of buckets.value) {
    if (!bucket.currentScope) continue
    count += Number(bucket.orderCount ?? 0)
    profit += Number(bucket.netProfit ?? 0)
  }
  return { count, profit }
})

const {
  lineChartRef,
  pieChartRef,
  ensureCharts,
  renderLineChart,
  renderPieChart,
} = useOverviewCharts({ trendPoints, typeStats, viewMode, trendSeriesName })

function toggleOrderExpand(orderId: number) {
  expandedOrderId.value = expandedOrderId.value === orderId ? null : orderId
}

onMounted(() => {
  void loadOverview()
})

watch(viewMode, () => {
  void loadOverview()
})

watch(calendarMonth, () => {
  if (viewMode.value === 'calendar') {
    void loadOverview()
  }
})

watch(monthYear, () => {
  if (viewMode.value === 'month') {
    void loadOverview()
  }
})

watch(yearWindowEnd, () => {
  if (viewMode.value === 'year') {
    void loadOverview()
  }
})

watch(
  () => overview.value,
  async () => {
    await nextTick()
    await ensureCharts()
    renderLineChart()
    renderPieChart()
  },
  { deep: true },
)

async function loadOverview() {
  const currentUser = getStoredCurrentUser()
  if (!currentUser) {
    pageError.value = '请先登录后查看订单总览'
    isLoading.value = false
    return
  }

  const currentRequest = ++requestSerial
  isLoading.value = true
  pageError.value = ''

  try {
    const response = await getPhotographyOrderOverview(buildQuery(currentUser.id))
    if (currentRequest !== requestSerial) {
      return
    }

    overview.value = response

    if (viewMode.value === 'calendar') {
      calendarBuckets.value = response.buckets ?? []
      calendarOrders.value = response.orders ?? []
      calendarActiveDate.value = response.selectedValue ?? null
      if (calendarMonth.value !== response.anchor) {
        calendarMonth.value = response.anchor
      }
      if (calendarSelectedDate.value !== (response.selectedValue ?? null)) {
        calendarSelectedDate.value = response.selectedValue ?? null
      }
    } else if (viewMode.value === 'month') {
      if (String(monthYear.value) !== response.anchor) {
        monthYear.value = Number(response.anchor)
      }
    } else if (String(yearWindowEnd.value) !== response.anchor) {
      yearWindowEnd.value = Number(response.anchor)
    }

    void router.replace({
      query: buildRouteQuery(),
    })
  } catch (error) {
    if (currentRequest !== requestSerial) {
      return
    }
    pageError.value = getErrorMessage(error, '订单总览加载失败')
  } finally {
    if (currentRequest === requestSerial) {
      isLoading.value = false
    }
  }
}

async function loadCalendarOrders() {
  const currentUser = getStoredCurrentUser()
  if (!currentUser || viewMode.value !== 'calendar' || !calendarSelectedDate.value) {
    return
  }

  const currentRequest = ++requestSerial

  try {
    const response = await getPhotographyOrders({
      userId: currentUser.id,
      status: 'all',
      shootDate: calendarSelectedDate.value,
    })
    if (currentRequest !== requestSerial) {
      return
    }

    calendarOrders.value = response

    void router.replace({
      query: buildRouteQuery(),
    })
  } catch (error) {
    if (currentRequest !== requestSerial) {
      return
    }
    pageError.value = getErrorMessage(error, '订单列表加载失败')
  }
}

function applyCalendarSelection(date: string) {
  calendarActiveDate.value = date
  calendarBuckets.value = calendarBuckets.value.map((bucket) => (
    bucket.selected === (bucket.key === date)
      ? bucket
      : { ...bucket, selected: bucket.key === date }
  ))
}

function buildQuery(userId: number) {
  if (viewMode.value === 'calendar') {
    return {
      userId,
      view: 'calendar' as const,
      anchor: calendarMonth.value,
      selectedDate: calendarSelectedDate.value ?? undefined,
    }
  }
  if (viewMode.value === 'month') {
    return {
      userId,
      view: 'month' as const,
      anchor: String(monthYear.value),
    }
  }
  return {
    userId,
    view: 'year' as const,
    anchor: String(yearWindowEnd.value),
  }
}

function buildRouteQuery() {
  if (viewMode.value === 'calendar') {
    return {
      view: 'calendar',
      anchor: calendarMonth.value,
      selectedDate: calendarSelectedDate.value ?? undefined,
    }
  }
  if (viewMode.value === 'month') {
    return {
      view: 'month',
      anchor: String(monthYear.value),
    }
  }
  return {
    view: 'year',
    anchor: String(yearWindowEnd.value),
  }
}

function handleBucketClick(bucket: PhotographyOrderOverviewBucket) {
  if (viewMode.value === 'calendar') {
    if (!bucket.currentScope || bucket.orderCount <= 0) {
      return
    }
    if (bucket.key === calendarSelectedDate.value) {
      return
    }
    const nextMonth = bucket.key.slice(0, 7)
    if (calendarMonth.value !== nextMonth) {
      calendarMonth.value = nextMonth
    }
    calendarSelectedDate.value = bucket.key
    applyCalendarSelection(bucket.key)
    void loadCalendarOrders()
    return
  }

  if (viewMode.value === 'month') {
    viewMode.value = 'calendar'
    calendarMonth.value = bucket.key.slice(0, 7)
    calendarSelectedDate.value = bucket.key
    return
  }

  viewMode.value = 'month'
  monthYear.value = Number(bucket.key)
}

function resolveInitialView(): PhotographyOrderOverviewView {
  const raw = String(route.query.view ?? '').trim().toLowerCase()
  if (raw === 'month' || raw === 'year') {
    return raw
  }
  return 'calendar'
}

function resolveInitialMonth() {
  const raw = String(route.query.anchor ?? '')
  if (resolveInitialView() === 'calendar' && /^\d{4}-\d{2}$/.test(raw)) {
    return raw
  }
  const now = new Date()
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`
}

function resolveInitialDate() {
  const raw = String(route.query.selectedDate ?? '')
  if (/^\d{4}-\d{2}-\d{2}$/.test(raw)) {
    return raw
  }
  return null
}

function resolveInitialYear() {
  const raw = Number(route.query.anchor)
  return Number.isFinite(raw) && raw > 2000 ? raw : new Date().getFullYear()
}
</script>

<template>
  <section class="photography-order-overview-page" aria-label="摄影订单总览">
    <PageHeader title="订单总览" back-to="/tools/photography-orders" back-label="返回订单页">
      <template #right>
        <MonthPicker
          v-if="viewMode === 'calendar'"
          class="overview-header-picker"
          :model-value="calendarMonth"
          @update:model-value="calendarMonth = $event"
        />
        <YearPicker
          v-else-if="viewMode === 'month'"
          class="overview-header-picker"
          :model-value="monthYear"
          @update:model-value="monthYear = $event"
        />
        <YearPicker
          v-else
          class="overview-header-picker"
          :model-value="yearWindowEnd"
          @update:model-value="yearWindowEnd = $event"
        />
      </template>
    </PageHeader>

    <SegmentedControl v-model="viewMode" :options="viewOptions" label="订单总览视图切换" variant="brand" />

    <section class="overview-hero">
      <div class="overview-hero-profit">
        <strong class="overview-hero-value" :class="netProfitClass(orderNetProfitValue)">{{ formatAmount(orderNetProfitValue) }}</strong>
        <div class="overview-hero-facts">
          <span>{{ scopeLabel }} <strong>{{ summary?.totalOrders ?? 0 }} 单</strong></span>
          <span>成本 <strong>{{ formatAmount(orderCostValue) }}</strong></span>
        </div>
      </div>
      <div v-if="heroTypeStats.length > 0" class="overview-hero-types">
        <article
          v-for="item in heroTypeStats"
          :key="item.type"
          :class="['overview-hero-type', `overview-hero-type--${item.accent}`]"
        >
          <strong>{{ item.label }} {{ item.orderCount }}</strong>
        </article>
      </div>
    </section>

    <p v-if="pageError" class="overview-page-error">{{ pageError }}</p>
    <CommonLoading v-else-if="isLoading" text="总览加载中..." />

    <template v-else>
      <section class="overview-panel">
        <div class="overview-panel-head">
          <strong>{{ bucketSectionTitle }}</strong>
          <span v-if="panelSummary.count > 0" class="overview-panel-summary">
            共 {{ panelSummary.count }} 单 · 净利润 <b :class="netProfitClass(panelSummary.profit)">{{ formatAmount(panelSummary.profit) }}</b>
          </span>
        </div>

        <div v-if="viewMode === 'calendar'" class="calendar-weekdays">
          <span v-for="label in weekdayLabels" :key="label">{{ label }}</span>
        </div>

        <div :class="viewMode === 'calendar' ? 'calendar-grid' : 'bucket-grid'">
          <button
            v-for="bucket in buckets"
            :key="bucket.key"
            type="button"
            :class="[
              'bucket-card',
              `bucket-card--${viewMode}`,
              {
                'is-selected': bucket.selected,
                'is-muted': !bucket.currentScope,
                'is-active': bucket.orderCount > 0,
                'is-weekend': viewMode === 'calendar' && !bucket.workdayLabel && isBucketWeekend(bucket.key),
              },
            ]"
            @click="handleBucketClick(bucket)"
          >
            <template v-if="viewMode === 'calendar'">
              <template v-if="bucket.currentScope">
                <span v-if="bucket.workdayLabel" class="calendar-day-badge is-workday">班</span>
                <span v-if="bucket.holidayLabel" class="calendar-day-badge is-holiday" :title="bucket.holidayLabel">休</span>
                <span class="calendar-day-number">{{ bucket.label }}</span>
                <span class="calendar-day-lunar">{{ formatLunarLabel(bucket.key) }}</span>
                <span v-if="bucket.orderCount > 0" class="calendar-day-dot" aria-hidden="true"></span>
              </template>
            </template>
            <template v-else>
              <div class="bucket-card-head">
                <strong>{{ bucket.label }}</strong>
                <span>{{ bucket.orderCount }} 单</span>
              </div>
              <strong class="bucket-card-amount" :class="amountTextClass(bucket.contractAmount)">{{ formatAmount(bucket.contractAmount) }}</strong>
              <span class="bucket-card-profit"><i>净利润</i><b :class="netProfitClass(bucket.netProfit)">{{ formatAmount(bucket.netProfit) }}</b></span>
            </template>
          </button>
        </div>
      </section>

      <section v-if="showCalendarOrders" class="overview-orders-panel">
        <div class="overview-panel-head">
          <strong>{{ periodTitle }}</strong>
          <span>{{ orders.length }} 单</span>
        </div>

        <p v-if="orders.length === 0" class="overview-empty">当前周期暂无订单</p>

        <div v-else class="overview-order-list">
          <PhotographyOrderCard
            v-for="order in orders"
            :key="order.id"
            :order="order"
            :expanded="expandedOrderId === order.id"
            :show-actions="false"
            @toggle="toggleOrderExpand(order.id)"
          />
        </div>
      </section>

      <section class="overview-charts-grid">
        <article class="chart-card chart-card--wide">
          <div class="chart-card-head">
            <div>
              <strong>收益趋势</strong>
            </div>
          </div>
          <div v-if="!lineHasData" class="chart-empty">当前周期还没有可展示的趋势数据</div>
          <div v-else ref="lineChartRef" class="chart-surface"></div>
        </article>

        <article class="chart-card">
          <div class="chart-card-head">
            <div>
              <strong>分类分布</strong>
            </div>
          </div>
          <div v-if="!pieHasData" class="chart-empty">当前周期暂无分类分布数据</div>
          <div v-else ref="pieChartRef" class="chart-surface chart-surface--pie"></div>
          <div v-if="pieHasData" class="type-legend">
            <article v-for="item in legendItems" :key="item.type" class="type-legend-item">
              <span class="type-dot" :style="{ backgroundColor: typeAccent(item.type) }"></span>
              <div>
                <strong>{{ item.label }}</strong>
                <p>{{ item.orderCount }} 单 · {{ formatAmount(item.contractAmount) }}</p>
              </div>
              <span class="type-legend-share">{{ item.share }}%</span>
            </article>
          </div>
        </article>
      </section>
    </template>
  </section>
</template>

<style scoped lang="scss" src="./style.scss"></style>

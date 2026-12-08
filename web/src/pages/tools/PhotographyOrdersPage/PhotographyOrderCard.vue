<script setup lang="ts">
// 摄影订单列表项公共组件：订单页与总览页共用同一套卡片结构与样式。
import type { PhotographyOrder } from '@/api/modules/tool'
import {
  amountTextClass,
  depositStatusClass,
  depositStatusLabel,
  finalStatusClass,
  finalStatusLabel,
  formatCurrency,
  formatDateTime,
  isCancelled,
  isFinalPaid,
  netProfitClass,
  orderTypeLabel,
} from './photographyOrderFormat'

withDefaults(defineProps<{
  order: PhotographyOrder
  expanded?: boolean
  showActions?: boolean
}>(), {
  expanded: false,
  showActions: true,
})

const emit = defineEmits<{
  toggle: []
  cancel: []
  edit: []
  delete: []
  collect: []
}>()
</script>

<template>
  <article :class="['order-card', { 'order-card-expanded': expanded }]" @click="emit('toggle')">
    <div class="order-card-top">
      <span class="order-card-avatar" aria-hidden="true">{{ orderTypeLabel(order.orderType).slice(0, 1) }}</span>
      <div class="order-card-customer">
        <strong>{{ orderTypeLabel(order.orderType) }}</strong>
        <p>{{ formatDateTime(order.shootAt) }}</p>
      </div>

      <div class="order-card-meta">
        <span :class="['order-card-deposit', depositStatusClass(order)]">{{ depositStatusLabel(order) }}</span>
        <span :class="['order-card-final', finalStatusClass(order)]">{{ finalStatusLabel(order) }}</span>
      </div>
      <button
        type="button"
        :class="['order-card-more', { 'is-open': expanded }]"
        :aria-label="expanded ? '收起详情' : '展开更多'"
        @click.stop="emit('toggle')"
      >
        <i class="order-card-more-arrow" aria-hidden="true"></i>
      </button>
    </div>

    <div class="order-card-stats">
      <span class="order-card-stat">
        <i>订金</i>
        <b :class="amountTextClass(order.depositAmount)">{{ formatCurrency(order.depositAmount) }}</b>
      </span>
      <span class="order-card-stat">
        <i>尾款</i>
        <b :class="amountTextClass(order.finalAmount)">{{ formatCurrency(order.finalAmount) }}</b>
      </span>
      <span class="order-card-stat">
        <i>成本</i>
        <b :class="amountTextClass(order.totalCost)">{{ formatCurrency(order.totalCost ?? 0) }}</b>
      </span>
    </div>

    <div class="order-card-profit">
      <span>净利润</span>
      <strong :class="netProfitClass(order.netProfit)">{{ formatCurrency(order.netProfit ?? 0) }}</strong>
    </div>

    <div v-if="expanded" class="order-card-bottom" @click.stop>
      <p v-if="order.address">地址：{{ order.address }}</p>
      <p v-if="order.contactInfo">联系方式：{{ order.contactInfo }}</p>
      <p v-if="order.remark">{{ order.remark }}</p>
    </div>

    <div v-if="expanded && (order.costs?.length ?? 0) > 0" class="order-card-costs" @click.stop>
      <div class="order-card-costs-head">
        <span>本单成本</span>
        <strong>{{ formatCurrency(order.totalCost) }}</strong>
      </div>
      <p v-for="cost in order.costs" :key="cost.id">
        {{ formatDateTime(cost.occurredAt) }} · {{ formatCurrency(cost.amount) }}<template v-if="cost.remark"> · {{ cost.remark }}</template>
      </p>
    </div>

    <div v-if="showActions && expanded" class="order-card-actions" @click.stop>
      <button
        class="order-card-action order-card-action-cancel"
        type="button"
        :disabled="isCancelled(order)"
        @click="emit('cancel')"
      >
        {{ isCancelled(order) ? '已取消' : '取消' }}
      </button>
      <button class="order-card-action order-card-action-edit" type="button" @click="emit('edit')">
        修改
      </button>
      <button class="order-card-action order-card-action-delete" type="button" @click="emit('delete')">
        删除
      </button>
      <button
        class="order-card-action order-card-action-primary"
        type="button"
        :disabled="isFinalPaid(order) || isCancelled(order)"
        @click="emit('collect')"
      >
        {{ isFinalPaid(order) ? '已收尾款' : '收尾款' }}
      </button>
    </div>
  </article>
</template>

<style scoped lang="scss">
.order-card {
  display: grid;
  gap: var(--space-10);
  padding: 12px 14px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-16);
  background: var(--color-bg-card);
  box-shadow: var(--color-shadow-soft);
  cursor: pointer;
}

.order-card-expanded {
  border-color: var(--color-bg-sky-grad-2);
  box-shadow: 0 8px 18px var(--color-ring-focus);
}

.order-card-top {
  display: flex;
  align-items: center;
  gap: var(--space-10);
}

.order-card-customer {
  flex: 1;
  min-width: 0;
  display: grid;
  gap: 2px;
}

.order-card-avatar {
  width: 38px;
  height: 38px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-pill);
  color: var(--color-brand);
  font-size: var(--font-size-14);
  font-weight: 700;
  background: var(--color-bg-brand-tint);
}

.order-card-customer strong {
  display: block;
  color: var(--color-text-primary);
  font-size: var(--font-size-14);
}

.order-card-customer p,
.order-card-bottom p {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-12);
  line-height: 1.35;
}

.order-card-meta {
  display: grid;
  gap: 4px;
  justify-items: end;
}

.order-card-more {
  align-self: center;
  width: 26px;
  height: 26px;
  padding: 0;
  display: inline-grid;
  place-items: center;
  border: none;
  border-radius: var(--radius-pill);
  background: var(--color-bg-soft);
  cursor: pointer;

  &.is-open {
    background: var(--color-bg-brand-soft);
  }
}

.order-card-more-arrow {
  width: 7px;
  height: 7px;
  border-right: 2px solid var(--color-text-tertiary);
  border-bottom: 2px solid var(--color-text-tertiary);
  transform: rotate(45deg);
  transition: transform 0.2s ease;
}

.order-card-more.is-open .order-card-more-arrow {
  border-color: var(--color-brand);
  transform: rotate(-135deg);
}

.order-card-type,
.order-card-deposit,
.order-card-final {
  padding: 0 8px;
  min-height: 22px;
  display: inline-grid;
  place-items: center;
  border-radius: var(--radius-pill);
  font-size: var(--font-size-12);
  font-weight: 700;
}

.order-card-type {
  color: var(--color-warning-strong);
  background: var(--color-warning-soft);
}

.order-card-deposit {
  color: var(--color-orange);
  background: var(--color-warning-soft);
}

.order-card-deposit--shot {
  color: var(--color-success-strong);
  background: var(--color-bg-success-soft);
}

.order-card-deposit--pending {
  color: var(--color-orange);
  background: var(--color-warning-soft);
}

.order-card-deposit--cancelled,
.order-card-final--cancelled {
  color: var(--color-text-muted);
  background: var(--color-bg-soft);
}

.order-card-final {
  color: var(--color-brand);
  background: var(--color-bg-brand-soft);
}

.order-card-final--paid {
  color: var(--color-success-strong);
  background: var(--color-bg-success-soft);
}

.order-card-final--pending {
  color: var(--color-brand);
  background: var(--color-bg-brand-soft);
}

.order-card-final--empty {
  color: var(--color-text-muted);
  background: var(--color-bg-soft);
}

.order-card-stats {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-8);
  padding-top: var(--space-10);
  border-top: 1px dashed var(--color-border-soft);
}

.order-card-stat {
  display: inline-flex;
  align-items: baseline;
  gap: 4px;
  min-width: 0;
}

.order-card-stat i {
  font-style: normal;
  color: var(--color-text-muted);
  font-size: var(--font-size-11);
  font-weight: 600;
}

.order-card-stat b {
  color: var(--color-danger);
  font-size: var(--font-size-12);
  font-weight: 700;
}

.order-card-stat b.is-zero {
  color: var(--color-text-muted);
}

.order-card-profit {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-8);
  padding: 10px 12px;
  border-radius: var(--radius-12);
  background: var(--color-bg-card-soft);
}

.order-card-profit span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-11);
  font-weight: 600;
}

.order-card-profit strong {
  font-size: var(--font-size-16);
  font-weight: 700;
}

.order-card-profit strong.is-profit {
  color: var(--color-danger);
}

.order-card-profit strong.is-loss {
  color: var(--color-success);
}

.order-card-profit strong.is-zero {
  color: var(--color-text-muted);
}

.order-card-bottom {
  display: grid;
  gap: 2px;
  padding-top: var(--space-10);
  border-top: 1px dashed var(--color-border-soft);
}

.order-card-costs {
  display: grid;
  gap: 4px;
  padding: var(--space-8) var(--space-10);
  border-radius: var(--radius-12);
  background: var(--color-surface-muted, rgba(0, 0, 0, 0.04));
}

.order-card-costs-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: var(--font-size-12);

  span {
    color: var(--color-text-secondary);
  }

  strong {
    color: var(--color-danger);
  }
}

.order-card-costs p {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-12);
  line-height: 1.35;
}

.order-card-actions {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--space-8);
}

.order-card-action {
  min-height: 38px;
  border-radius: var(--radius-14);
  font-size: var(--font-size-13);
  font-weight: 700;
  cursor: pointer;
}

.order-card-action-delete {
  border: 1px solid var(--color-danger-soft);
  color: var(--color-danger);
  background: var(--color-bg-card);
}

.order-card-action-edit {
  border: 1px solid var(--color-border-blue);
  color: var(--color-brand);
  background: var(--color-bg-brand-soft);
}

.order-card-action-cancel {
  border: 1px solid var(--color-border);
  color: var(--color-text-tertiary);
  background: var(--color-bg-card);
}

.order-card-action-primary {
  border: none;
  color: var(--color-text-inverse);
  background: linear-gradient(180deg, var(--color-brand-strong) 0%, var(--color-brand) 100%);
}

.order-card-action:disabled,
.order-card-action-primary:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
</style>

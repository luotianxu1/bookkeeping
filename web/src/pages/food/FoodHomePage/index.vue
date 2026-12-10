<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import CommonButton from '@/components/common/CommonButton/index.vue'
import CommonFeedback from '@/components/common/CommonFeedback/index.vue'
import CommonLoading from '@/components/common/CommonLoading/index.vue'
import {
  createFoodOrder,
  getFoodDishes,
  getFoodHome,
  getFoodOrder,
  type FoodDish,
  type FoodHomeData,
  type FoodManagementCard,
} from '@/api/modules/food'
import { getStoredCurrentUser } from '@/utils/current-user'
import { getFoodDishListPath, getFoodDishMenuPath, getFoodMenuDetailPath, getFoodMenuPath } from '../shared'
import { getErrorMessage } from '@/api/request'

const router = useRouter()

const homeData = ref<FoodHomeData | null>(null)
const isLoading = ref(true)
const pageError = ref('')
const feedbackVisible = ref(false)
const feedbackMessage = ref('')
const feedbackType = ref<'success' | 'error'>('success')
const publishedDishes = ref<FoodDish[]>([])

const managementCards = computed<FoodManagementCard[]>(() => {
  const cards = homeData.value?.managementCards ?? []
  return [
    {
      key: 'menus',
      title: '菜单列表',
      description: '查看已生成菜单与安排',
      count: 0,
      path: getFoodMenuPath(),
    },
    ...cards,
  ]
})

onMounted(() => {
  void loadPage()
})

async function loadPage() {
  const currentUser = getStoredCurrentUser()
  if (!currentUser) {
    pageError.value = '请先登录后查看餐饮页面'
    isLoading.value = false
    return
  }

  isLoading.value = true
  pageError.value = ''

  try {
    homeData.value = await getFoodHome(currentUser.id)
  } catch (error) {
    pageError.value = getErrorMessage(error, '餐饮首页加载失败')
  } finally {
    isLoading.value = false
  }
}

/** Fisher-Yates 无偏洗牌：返回一个新的乱序数组，不改动入参 */
function shuffleDishes<T>(list: T[]): T[] {
  const result = [...list]
  for (let i = result.length - 1; i > 0; i -= 1) {
    const j = Math.floor(Math.random() * (i + 1))
    const temp = result[i]
    result[i] = result[j]
    result[j] = temp
  }
  return result
}

async function createTodayMenu() {
  const currentUser = getStoredCurrentUser()
  if (!currentUser) {
    showFeedback('请先登录后再生成菜单', 'error')
    return
  }

  try {
    if (publishedDishes.value.length === 0) {
      publishedDishes.value = await getFoodDishes({
        userId: currentUser.id,
        status: 'published',
      })
    }

    // 按 id 去重，避免同一菜品重复入选
    const uniqueDishes = Array.from(new Map(publishedDishes.value.map((dish) => [dish.id, dish])).values())

    // 尽量避开最近一单已选菜品；拉取失败不影响生成菜单
    const recentDishIds = new Set<number>()
    const latestOrderId = homeData.value?.recentMenus?.[0]?.orderId
    if (latestOrderId) {
      try {
        const latestOrder = await getFoodOrder(latestOrderId)
        latestOrder.dishes.forEach((item) => recentDishIds.add(item.dishId))
      } catch {
        // 忽略：无法读取最近菜单时退化为纯随机
      }
    }
    const freshPool = uniqueDishes.filter((dish) => !recentDishIds.has(dish.id))

    let picks = shuffleDishes(freshPool).slice(0, 3)
    if (picks.length < 3) {
      // 新鲜菜品不足时用最近一单菜品补齐，保证菜单数量
      const pickedIds = new Set(picks.map((dish) => dish.id))
      const fallback = uniqueDishes.filter((dish) => !pickedIds.has(dish.id))
      picks = [...picks, ...shuffleDishes(fallback).slice(0, 3 - picks.length)]
    }
    if (picks.length === 0) {
      showFeedback('暂无可用菜品', 'error')
      return
    }

    await createFoodOrder({
      userId: currentUser.id,
      dishIds: picks.map((item) => item.id),
    })
    showFeedback('今日菜单已生成', 'success')
    await loadPage()
  } catch (error) {
    showFeedback(getErrorMessage(error, '生成菜单失败'), 'error')
  }
}

function navigateByCard(card: FoodManagementCard) {
  void router.push(resolveManagementPath(card))
}

function goRecentMenu(orderId: number) {
  void router.push(getFoodMenuDetailPath(orderId))
}

function goMenu() {
  void router.push(getFoodDishMenuPath())
}

function showFeedback(message: string, type: 'success' | 'error') {
  feedbackMessage.value = message
  feedbackType.value = type
  feedbackVisible.value = true
}

function resolveManagementPath(card: Pick<FoodManagementCard, 'key' | 'path'>) {
  if (card.key === 'dishes') {
    return getFoodDishListPath()
  }

  if (card.key === 'menus') {
    return getFoodMenuPath()
  }

  if (card.key === 'dish-categories') {
    return '/food/categories'
  }

  if (card.key === 'ingredients') {
    return '/food/ingredients'
  }

  if (card.key === 'ingredient-categories') {
    return '/food/ingredient-categories'
  }

  if (card.path === '/food/admin/ingredients') {
    return '/food/ingredients'
  }

  if (card.path === '/food/admin/ingredient-categories') {
    return '/food/ingredient-categories'
  }

  return card.path
}
</script>

<template>
  <section class="food-home-page stagger-in" aria-label="餐饮首页">
    <CommonLoading v-if="isLoading" text="餐饮页面加载中..." />

    <template v-if="!pageError && homeData">
      <section class="hero-card">
        <div class="hero-title-wrap">
          <h2>{{ homeData.heroTitle }}</h2>
        </div>

        <div class="hero-actions">
          <CommonButton class="hero-action hero-action-primary" @click="goMenu">
            去点菜
          </CommonButton>
          <CommonButton class="hero-action hero-action-secondary" variant="secondary" @click="createTodayMenu">
            今日菜单
          </CommonButton>
        </div>
      </section>

      <section class="section-block">
        <h2>管理中心</h2>
        <div class="card-grid">
          <button v-for="card in managementCards" :key="card.key" type="button" class="manager-card"
            @click="navigateByCard(card)">
            <strong>{{ card.title }}</strong>
            <span>{{ card.description }}</span>
          </button>
        </div>
      </section>

      <section class="section-block">
        <div class="section-head">
          <h2>最近菜单</h2>
          <RouterLink class="section-link" :to="getFoodMenuPath()">查看全部</RouterLink>
        </div>

        <button v-for="menu in homeData.recentMenus" :key="menu.orderId" type="button" class="recent-row"
          @click="goRecentMenu(menu.orderId)">
          <div>
            <strong>{{ menu.title }}</strong>
            <span>{{ menu.summary }}</span>
          </div>
        </button>
      </section>
    </template>

    <p v-else class="page-error">{{ pageError }}</p>

    <CommonFeedback v-model="feedbackVisible" :message="feedbackMessage" :type="feedbackType" />
  </section>
</template>

<style scoped lang="scss" src="./style.scss"></style>

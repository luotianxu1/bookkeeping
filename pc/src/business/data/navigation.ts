// 底部导航静态数据：定义底部导航的四个主入口。
import type { NavItem } from '@/business/types/navigation'

export const mainNavItems: NavItem[] = [
  { label: '财务', section: 'finance', path: '/finance' },
  { label: '餐饮', section: 'food', path: '/food' },
  { label: '工具', section: 'tools', path: '/tools' },
  { label: '我的', section: 'profile', path: '/profile' },
]

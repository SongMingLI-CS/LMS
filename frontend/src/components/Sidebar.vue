<template>
    <aside id="sidenav" :aria-label="$t('common.mainNav')" @keydown.tab="loop">
        <div class="identity">
            <BrandMark />
            <div class="side-label">
                <strong>{{ $t('ui.brand') }}</strong>
            </div>
            <button class="icon-btn close-drawer" :aria-label="$t('ui.close')" @click="$emit('close')">
                <ion-icon name="close-outline" />
            </button>
        </div>
        <nav :aria-label="$t('common.mainNav')">
            <section v-for="group in groups" :key="group.key">
                <p class="side-label">{{ $t('ui.' + group.key) }}</p>
                <RouterLink
                    v-for="item in group.items"
                    :key="item.id"
                    :to="PAGE_PATHS[item.id]"
                    :aria-label="$t(item.titleKey)"
                    :title="$t(item.titleKey)"
                    class="nav-item"
                    :class="{ active: s.currentPage === item.id }"
                    @click="$emit('close')"
                >
                    <ion-icon :name="item.icon" aria-hidden="true" />
                    <span class="side-label">{{ $t(item.titleKey) }}</span>
                    <span class="nav-total side-label" v-if="item.id === 'manageBorrow' && s.pendingReservations.length">{{
                        s.pendingReservations.length
                    }}</span>
                </RouterLink>
            </section>
        </nav>
        <div class="side-foot">
            <div class="side-label">
                <span>{{ s.currentUser?.name || s.currentUser?.username }}</span>
            </div>
            <button class="nav-item" @click="s.handleLogout()" :title="$t('common.logout')" :aria-label="$t('common.logout')">
                <ion-icon name="log-out-outline" /><span class="side-label">{{ $t('common.logout') }}</span>
            </button>
        </div>
    </aside>
</template>
<script setup lang="ts">
import { computed } from 'vue'
import { PAGE_PATHS } from '../router'
import { useLms } from '../lms'
import BrandMark from './ui/BrandMark.vue'
const props = defineProps<{ drawer: boolean }>()
defineEmits<{ close: [] }>()
const s = useLms()
const groups = computed(() =>
    [
        { key: 'service', ids: ['dashboard', 'manageBooks', 'records'] },
        { key: 'admin', ids: ['manageBorrow', 'analysis', 'manageUsers', 'auditLogs'] },
        { key: 'userSpace', ids: ['profile'] }
    ]
        .map((g) => ({ key: g.key, items: s.visiblePages.filter((page) => g.ids.includes(page.id)) }))
        .filter((g) => g.items.length)
)
function loop(event: KeyboardEvent) {
    if (!props.drawer) return
    const nodes = (event.currentTarget as HTMLElement).querySelectorAll<HTMLElement>('button,a')
    const first = nodes[0],
        last = nodes[nodes.length - 1]
    if ((event.shiftKey && event.target === first) || (!event.shiftKey && event.target === last)) {
        event.preventDefault()
        const target = event.shiftKey ? last : first
        target.focus()
    }
}
</script>

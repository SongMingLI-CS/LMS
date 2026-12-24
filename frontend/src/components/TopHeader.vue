<template>
    <header class="masthead">
        <div class="masthead-inner">
            <button
                v-if="narrow"
                id="toggle-menu"
                type="button"
                class="icon-btn"
                :aria-label="$t('ui.menu')"
                aria-controls="sidenav"
                :aria-expanded="drawer"
                @click="$emit('toggle')"
            >
                <ion-icon name="menu-outline" />
            </button>
            <RouterLink class="identity" to="/" :aria-label="$t('page.dashboard')"
                ><BrandMark /><strong>{{ $t('ui.brand') }}</strong></RouterLink
            >
            <nav v-if="!narrow" class="navigation" :aria-label="$t('common.mainNav')">
                <RouterLink
                    v-for="item in pages"
                    :key="item.id"
                    :to="PAGE_PATHS[item.id]"
                    :title="$t(item.titleKey)"
                    :class="{ active: s.currentPage === item.id }"
                    >{{ $t(item.titleKey) }}</RouterLink
                >
            </nav>
            <div class="utilities">
                <LangSwitch />
                <RouterLink class="identity-link" to="/profile" :title="$t('page.profile')" :aria-label="$t('page.profile')">
                    <ion-icon name="person-outline" /><span>{{ $t('dash.hello', { name }) }}</span>
                </RouterLink>
                <button v-if="!narrow" class="sign-out icon-btn" type="button" :title="$t('common.logout')" @click="s.handleLogout()">
                    <ion-icon name="log-out-outline" /><span class="sr-only">{{ $t('common.logout') }}</span>
                </button>
            </div>
        </div>
    </header>
</template>
<script setup lang="ts">
import { computed } from 'vue'
import { useLms } from '../lms'
import { PAGE_PATHS } from '../router'
import LangSwitch from './ui/LangSwitch.vue'
import BrandMark from './ui/BrandMark.vue'
defineProps<{ drawer: boolean; narrow: boolean }>()
defineEmits<{ toggle: [] }>()
const s = useLms()
const name = computed(() => s.currentUser?.name || s.currentUser?.username || '')
const pages = computed(() => s.visiblePages.filter((item) => item.id !== 'profile'))
</script>

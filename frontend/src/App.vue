<template>
    <div class="layout" :class="{ 'drawer-open': drawer }" @keydown.esc="closeDrawer">
        <ToastStack />
        <AuthShell v-if="!s.currentUser" />
        <template v-else>
            <a href="#content" class="skip-nav">{{ $t('ui.skip') }}</a>
            <button v-if="drawer" type="button" tabindex="-1" class="scrim" :aria-label="$t('ui.close')" @click="closeDrawer" />
            <Sidebar v-if="narrow" :drawer="drawer" :inert="s.isModalOpen || (narrow && !drawer)" @close="closeDrawer" />
            <div class="page" :inert="drawer || s.isModalOpen">
                <TopHeader :drawer="drawer" :narrow="narrow" @toggle="toggleMenu" />
                <main ref="content" id="content" tabindex="-1">
                    <div class="page-body">
                        <div v-if="!online || s.loadError" class="banner" role="alert">
                            <ion-icon name="alert-circle-outline" />
                            <span>{{ online ? s.loadError : $t('ui.offline') }}</span>
                            <button class="link" v-if="online" @click="s.fetchAllData()">{{ $t('toast.retry') }}</button>
                        </div>
                        <RouterView v-slot="{ Component }"><component :is="Component" :key="s.currentPage" /></RouterView>
                    </div>
                </main>
            </div>
        </template>
        <Modal />
    </div>
</template>
<script setup lang="ts">
import { ref, watch, onMounted, onUnmounted, nextTick } from 'vue'
import { useRoute } from 'vue-router'
import { useLms } from './lms.js'
import AuthShell from './components/AuthShell.vue'
import Sidebar from './components/Sidebar.vue'
import TopHeader from './components/TopHeader.vue'
import ToastStack from './components/ToastStack.vue'
import Modal from './components/Modal.vue'

const s = useLms()
const route = useRoute()
const media = window.matchMedia('(max-width: 1100px)')
const narrow = ref(media.matches)
const drawer = ref(false)
const online = ref(navigator.onLine !== false)
const content = ref<HTMLElement | null>(null)
function checkNetwork() {
    online.value = navigator.onLine !== false
}
function resize() {
    narrow.value = media.matches
    drawer.value = false
}
function closeDrawer() {
    if (!drawer.value) return
    drawer.value = false
    nextTick(() => document.querySelector<HTMLElement>('#toggle-menu')?.focus())
}
function toggleMenu() {
    if (narrow.value) {
        drawer.value = true
        nextTick(() => document.querySelector<HTMLElement>('#sidenav .close-drawer')?.focus())
    }
}
watch(
    () => route.meta.page,
    (page, previous) => {
        if (typeof page !== 'string') return
        if (s.currentPage !== page) s.currentPage = page
        // Other sessions can change loans after login. Initial load and writes have their own reads.
        const needsLoans = page === 'manageBorrow' || page === 'records' || page === 'dashboard'
        if (previous && needsLoans && s.currentUser && !s.loadingRecords && !s.circulationBusy) {
            void s.loadRecords()
        }
        drawer.value = false
        if (s.isModalOpen) s.closeModal()
        nextTick(() => {
            if (content.value) content.value.scrollTop = 0
        })
    },
    { immediate: true }
)
watch(
    () => s.currentUser?.id,
    () => {
        drawer.value = false
    }
)
onMounted(() => {
    window.addEventListener('offline', checkNetwork)
    window.addEventListener('online', checkNetwork)
    media.addEventListener('change', resize)
    if (s.currentUser) s.fetchAllData()
})
onUnmounted(() => {
    window.removeEventListener('offline', checkNetwork)
    window.removeEventListener('online', checkNetwork)
    media.removeEventListener('change', resize)
})
</script>

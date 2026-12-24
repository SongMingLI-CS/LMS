<template>
    <nav class="pager" :aria-label="$t('common.pageLabel', { page: page + 1, total: pages })">
        <span v-if="count != null">{{ $t(catalog ? 'ui.count' : 'common.unitRecords', { n: count }) }}</span>
        <span class="pages">
            <button
                type="button"
                class="icon-btn"
                :disabled="busy || page <= 0"
                :aria-label="$t('ui.prev')"
                @click="$emit('move', page - 1)"
            >
                <ion-icon name="chevron-back-outline" />
            </button>
            <span>{{ $t('common.pageLabel', { page: page + 1, total: pages }) }}</span>
            <button
                type="button"
                class="icon-btn"
                :disabled="busy || page >= pages - 1"
                :aria-label="$t('ui.next')"
                @click="$emit('move', page + 1)"
            >
                <ion-icon name="chevron-forward-outline" />
            </button>
        </span>
    </nav>
</template>
<script setup lang="ts">
defineProps<{ page: number; pages: number; count?: number; busy?: boolean; catalog?: boolean }>()
defineEmits<{ move: [page: number] }>()
</script>

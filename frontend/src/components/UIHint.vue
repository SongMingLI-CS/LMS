<template>
    <p class="empty-hint">
        <ion-icon :name="icon || 'file-tray-outline'" aria-hidden="true" />
        <span>{{ text || $t('common.empty') }}</span>
        <slot />
    </p>
</template>
<script setup lang="ts">
defineProps<{ text?: string; icon?: string }>()
</script>

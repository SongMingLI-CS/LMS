<template>
    <button class="locale" type="button" :title="$t('lang.switchTo')" :aria-label="$t('lang.switchTo')" @click="toggle">
        <ion-icon name="language-outline" aria-hidden="true" />{{ locale === 'zh-CN' ? 'EN' : '中文' }}
    </button>
</template>
<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { setLocale } from '../../i18n'
const { locale } = useI18n()
function toggle() {
    setLocale(locale.value === 'zh-CN' ? 'en' : 'zh-CN')
}
</script>

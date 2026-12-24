<template>
    <span class="tag" :class="tone">{{ known ? $t('status.' + state) : $t('ui.unknown') }}</span>
</template>
<script setup lang="ts">
import { computed } from 'vue'
const props = defineProps<{ state: string }>()
const tones = { borrowed: 'ok', returned: 'dim', reserved: 'amber', awaiting_pickup: 'blue', overdue: 'danger', expired: 'dim' }
const known = computed(() => Object.hasOwn(tones, props.state))
const tone = computed(() => (known.value ? tones[props.state] : 'dim'))
</script>

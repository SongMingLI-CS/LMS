<template>
    <span class="book-cover" :style="{ '--binding': ink, '--jacket': paper }" aria-hidden="true">
        <span v-if="caption" class="cover-caption"
            ><span v-for="(line, i) in caption" :key="i">{{ line }}</span></span
        >
        <span v-else class="cover-ornament"></span>
        <img v-if="safeCover && failed !== safeCover" :src="safeCover" alt="" loading="lazy" @error="failed = safeCover" />
    </span>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
const props = defineProps<{ title?: string; cover?: string; seed?: number | string }>()
const colors = [
    ['#f4e9d2', '#304c68'],
    ['#24384a', '#e2d5ad'],
    ['#fcf2db', '#7e4035'],
    ['#233933', '#b9c9bc'],
    ['#f7f2e9', '#556e73'],
    ['#382e22', '#d1b58b'],
    ['#f6e7ca', '#485064'],
    ['#213952', '#b2c4d6']
]
const failed = ref('')
const palette = computed(() => {
    const seed = String(props.seed ?? props.title ?? '')
    const index = Array.from(seed).reduce((n, x) => (n * 31 + x.charCodeAt(0)) % colors.length, 0)
    return colors[index]
})
const ink = computed(() => palette.value[0])
const paper = computed(() => palette.value[1])
// Avoid partial titles on the small fallback binding. Always show the full title beside it.
const caption = computed(() => {
    const title = props.title?.trim()
    if (!title || !/^\p{Script=Han}{1,6}$/u.test(title)) return null
    const chars = Array.from(title)
    if (chars.length <= 3) return [title]
    const split = Math.ceil(chars.length / 2)
    return [chars.slice(0, split).join(''), chars.slice(split).join('')]
})
// Match the application's image policy, with no third-party requests or credentials.
const safeCover = computed(() => {
    if (!props.cover) return ''
    try {
        const url = new URL(props.cover, window.location.origin)
        if (
            url.origin === window.location.origin &&
            !url.username &&
            !url.password &&
            !url.pathname.startsWith('/api/') &&
            /\.(?:jpe?g|webp|png|avif)$/i.test(url.pathname)
        )
            return url.href
    } catch {
        /* show the generated binding */
    }
    return ''
})
</script>

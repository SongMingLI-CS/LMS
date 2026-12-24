<template>
    <div class="toasts" aria-live="polite" aria-atomic="false">
        <TransitionGroup name="toast">
            <section
                class="notice"
                v-for="toast in s.toasts"
                :key="toast.id"
                :class="{ failure: toast.type === 'error', announcement: toast.type === 'announcement' }"
            >
                <ion-icon :name="toast.type === 'error' ? 'alert-circle' : 'checkmark-circle'" aria-hidden="true" />
                <div>
                    <strong>{{ toast.title }}</strong>
                    <p v-if="toast.text">{{ toast.text }}</p>
                </div>
                <button
                    v-if="toast.type !== 'announcement'"
                    class="icon-btn"
                    type="button"
                    :aria-label="$t('ui.close')"
                    @click="s.toasts = s.toasts.filter((t) => t.id !== toast.id)"
                >
                    <ion-icon name="close-outline" />
                </button>
            </section>
        </TransitionGroup>
    </div>
</template>
<script setup lang="ts">
import { useLms } from '../lms'
const s = useLms()
</script>

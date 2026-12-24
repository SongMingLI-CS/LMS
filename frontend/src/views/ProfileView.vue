<template>
    <section class="profile-view stack" v-if="s.currentUser">
        <div class="panel profile-card">
            <span class="avatar">{{ (s.currentUser.name || s.currentUser.username || '—').slice(0, 1) }}</span>
            <div>
                <h2>{{ s.currentUser.name || s.currentUser.username }}</h2>
                <p>{{ s.currentUser.username }} · {{ $t(roleLabelKey(s.currentUser.role)) }}</p>
            </div>
        </div>
        <section class="panel">
            <h3>{{ $t('profile.title') }}</h3>
            <form @submit.prevent="s.handleUpdateProfile()">
                <label
                    >{{ $t('profile.displayName')
                    }}<input class="field" v-model.trim="s.profileForm.name" :placeholder="$t('profile.namePh')" required maxlength="255"
                /></label>
                <button class="btn" :disabled="s.isLoading || !s.profileForm.name || s.profileForm.name === s.currentUser.name">
                    {{ $t('common.save') }}
                </button>
            </form>
        </section>
        <section class="toolbar panel">
            <div>
                <h3>{{ $t('profile.security') }}</h3>
                <p class="note">{{ $t('ui.passwordNote') }}</p>
            </div>
            <button class="btn secondary" @click="password"><ion-icon name="lock-closed-outline" />{{ $t('profile.changePwd') }}</button>
        </section>
    </section>
</template>
<script setup lang="ts">
import { useLms } from '../lms'
import { roleLabelKey } from '../utils/helpers'
const s = useLms()
function password() {
    s.closeModal()
    s.modalType = 'password'
    s.isModalOpen = true
}
</script>

<template>
    <section v-if="s.isSuperAdmin" class="stack">
        <div class="toolbar">
            <div>
                <h2>{{ $t('page.manageUsers') }}</h2>
                <p class="note">{{ $t('ui.roleGuide') }}</p>
            </div>
            <button class="btn" @click="s.openUserModal(null)"><ion-icon name="person-add-outline" />{{ $t('users.add') }}</button>
        </div>
        <div class="panel table-panel">
            <form class="search-row" role="search" @submit.prevent="s.loadUsers(0)">
                <div class="search">
                    <ion-icon name="search-outline" />
                    <input
                        v-model="s.userSearchQuery"
                        type="search"
                        :placeholder="$t('users.searchPh')"
                        :aria-label="$t('users.searchPh')"
                    />
                </div>
                <button class="btn secondary">{{ $t('ui.search') }}</button>
            </form>
            <table class="listing accounts">
                <thead>
                    <tr>
                        <th>{{ $t('users.colName') }}</th>
                        <th>{{ $t('users.colUsername') }}</th>
                        <th>{{ $t('users.colRole') }}</th>
                        <th>{{ $t('ui.userStatus') }}</th>
                        <th>{{ $t('users.colActions') }}</th>
                    </tr>
                </thead>
                <tbody>
                    <tr v-for="u in s.filteredUsers" :key="u.id">
                        <td>
                            <b>{{ u.name || u.username }}</b>
                            <span v-if="u.id === s.currentUser?.id" class="count">{{ $t('ui.myself') }}</span
                            ><small>#{{ u.id }}</small>
                        </td>
                        <td>
                            {{ u.username }}<small>{{ u.email || '—' }}</small>
                        </td>
                        <td>{{ u.disabled ? '—' : $t(roleLabelKey(u.role)) }}</td>
                        <td>
                            <span class="tag" :class="u.disabled ? 'dim' : u.verified ? 'ok' : 'amber'">{{
                                $t(u.disabled ? 'ui.disabled' : u.verified ? 'ui.active' : 'ui.unverified')
                            }}</span>
                        </td>
                        <td>
                            <div class="actions" v-if="!u.disabled">
                                <button :data-edit-user="u.id" class="link" @click="s.openUserModal(u)">{{ $t('users.edit') }}</button>
                                <button
                                    class="link destructive"
                                    v-if="u.id !== s.currentUser?.id"
                                    :data-disable-user="u.id"
                                    @click="s.handleDeleteUser(u)"
                                >
                                    {{ $t('ui.disable') }}
                                </button>
                            </div>
                            <span v-else class="muted">—</span>
                        </td>
                    </tr>
                    <tr v-if="!s.filteredUsers.length" class="empty-row">
                        <td colspan="5"><UIHint :text="$t('users.empty')" /></td>
                    </tr>
                </tbody>
            </table>
            <PagerBar :page="s.userPage" :pages="s.userTotalPages" :count="s.userTotalElements" @move="s.loadUsers" />
        </div>
    </section>
</template>
<script setup lang="ts">
import { useLms } from '../lms'
import { roleLabelKey } from '../utils/helpers'
import PagerBar from '../components/ui/PagerBar.vue'
import UIHint from '../components/UIHint.vue'
const s = useLms()
</script>

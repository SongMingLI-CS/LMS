<template>
    <section v-if="s.isSuperAdmin" class="stack">
        <div class="toolbar">
            <div>
                <h2>{{ $t('audit.title') }}</h2>
                <p class="note">{{ $t('ui.logHint') }} {{ $t('audit.onlySuper') }}</p>
            </div>
            <button class="btn secondary" @click="s.fetchAuditLogs(0)"><ion-icon name="refresh-outline" />{{ $t('ui.refresh') }}</button>
        </div>
        <div class="panel table-panel">
            <table class="listing logs">
                <thead>
                    <tr>
                        <th>{{ $t('audit.colTime') }}</th>
                        <th>{{ $t('audit.colUser') }}</th>
                        <th>{{ $t('audit.colAction') }}</th>
                        <th>{{ $t('audit.colDetail') }}</th>
                    </tr>
                </thead>
                <tbody>
                    <tr v-for="entry in s.auditLogs" :key="entry.id">
                        <td class="numeral">{{ entry.timestamp?.replace('T', ' ').slice(0, 19) || '—' }}</td>
                        <td>
                            <b>{{ entry.username }}</b>
                        </td>
                        <td>
                            <span class="tag dim">{{ entry.action }}</span>
                        </td>
                        <td>{{ entry.details || '—' }}</td>
                    </tr>
                    <tr v-if="!s.auditLogs.length" class="empty-row">
                        <td colspan="4"><UIHint :text="$t('audit.empty')" /></td>
                    </tr>
                </tbody>
            </table>
            <PagerBar :page="s.auditLogPage" :pages="s.auditLogTotalPages" @move="s.fetchAuditLogs" />
        </div>
    </section>
</template>
<script setup lang="ts">
import { useLms } from '../lms'
import PagerBar from '../components/ui/PagerBar.vue'
import UIHint from '../components/UIHint.vue'
const s = useLms()
</script>

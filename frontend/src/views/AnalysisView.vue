<template>
    <section class="stack" v-if="s.isAdmin">
        <div class="toolbar">
            <div>
                <h2>{{ $t('page.analysis') }}</h2>
                <p class="note">{{ $t('ui.analyticsHint') }}</p>
            </div>
            <button class="btn secondary" @click="s.fetchAllData()"><ion-icon name="refresh-outline" />{{ $t('ui.refresh') }}</button>
        </div>
        <div class="reports">
            <article v-for="report in reports" :key="report.id" class="panel report">
                <div class="section-head">
                    <h3>{{ report.title }}</h3>
                    <button
                        class="icon-btn"
                        :title="$t('ui.download')"
                        :disabled="s.downloading || !report.rows.length"
                        :aria-label="$t('ui.export') + ' ' + report.title"
                        @click="s.handleExportAnalysis(report.id, report.id + '.xlsx')"
                    >
                        <ion-icon name="download-outline" />
                    </button>
                </div>
                <p class="note" v-if="report.hint">{{ report.hint }}</p>
                <UIHint v-if="!report.rows.length" :text="$t('ui.chartEmpty')" icon="stats-chart-outline" />
                <div class="report-body" v-else>
                    <div
                        v-if="report.id === 'categories' && report.max > 0"
                        class="ring"
                        :style="{ background: s.pieChartStyle }"
                        aria-hidden="true"
                    >
                        <span
                            >{{ report.rows.length }}<small>{{ $t('ui.subject') }}</small></span
                        >
                    </div>
                    <ol>
                        <li v-for="(row, i) in report.rows" :key="i">
                            <span class="index" v-if="report.id !== 'categories'">{{ i + 1 }}</span>
                            <i v-else class="legend" :style="{ backgroundColor: s.chartColors[i % s.chartColors.length] }" />
                            <div class="cell-copy">
                                <span>{{ row.label || $t('ui.unknown') }}</span>
                                <div v-if="report.max && report.id !== 'categories'" class="track" aria-hidden="true">
                                    <div :style="{ width: (100 * row.value) / report.max + '%' }" />
                                </div>
                            </div>
                            <b class="numeral" v-if="row.value != null">{{ row.value }}</b>
                            <small v-else>{{ row.date || $t('ui.notBorrowed') }}</small>
                        </li>
                    </ol>
                </div>
            </article>
        </div>
    </section>
</template>
<script setup lang="ts">
import { computed } from 'vue'
import { useI18n } from 'vue-i18n'
import { useLms } from '../lms'
import UIHint from '../components/UIHint.vue'
const s = useLms()
const { t } = useI18n()
type Row = { label: string; value?: number; date?: string }
function report(id: string, key: string, rows: Row[], hint = '') {
    return { id, title: t(key), rows, hint: hint ? t(hint) : '', max: rows.reduce((max, row) => Math.max(max, row.value || 0), 0) }
}
const reports = computed(() => [
    report(
        'popular-books',
        'analysis.popular',
        s.popularBooks.map((b) => ({ label: b.title, value: b.borrowCount }))
    ),
    report(
        'categories',
        'analysis.categories',
        s.categoryStats.map((c) => ({ label: c.category || t('ui.unclassified'), value: c.count }))
    ),
    report(
        'peak-times',
        'analysis.peak',
        s.peakTimeStats.map((p) => ({ label: p.hourSlot, value: p.count })),
        'ui.peakHint'
    ),
    report(
        'active-users',
        'analysis.active',
        s.activeUsers.map((u) => ({ label: u.name, value: u.borrowCount })),
        'ui.activeHint'
    ),
    report(
        'overdue-users',
        'ui.overdueList',
        s.overdueUsers.map((u) => ({ label: u.name, value: u.overdueCount }))
    ),
    report(
        'stagnant-books',
        'analysis.stagnant',
        s.stagnantBooks.map((b) => ({ label: b.title, date: b.lastBorrowTime?.slice(0, 10) })),
        'ui.lastLoan'
    )
])
</script>

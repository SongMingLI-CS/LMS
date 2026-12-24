<template>
    <div class="veil" v-if="s.isModalOpen" @mousedown.self="dismiss" @keydown.esc.stop.prevent="dismiss" @keydown.tab="trap">
        <section role="dialog" ref="panel" class="dialog" tabindex="-1" aria-modal="true" aria-labelledby="modal-title">
            <div class="section-head">
                <h2 id="modal-title">{{ $t(title) }}</h2>
                <button class="icon-btn" :aria-label="$t('ui.close')" type="button" @click="dismiss" :disabled="s.isLoading">
                    <ion-icon name="close-outline" />
                </button>
            </div>
            <div v-if="s.modalType === 'details'" class="book-preview">
                <div class="book-row">
                    <BookCover :title="b.title" :seed="b.id" :cover="b.cover" />
                    <div class="cell-copy">
                        <h2>{{ b.title }}</h2>
                        <p>{{ b.author }}</p>
                        <small>{{ b.category || $t('ui.unclassified') }}</small>
                    </div>
                </div>
                <dl class="details">
                    <dt>ISBN</dt>
                    <dd>{{ b.isbn }}</dd>
                    <dt v-if="b.publisher">{{ $t('ui.publisher') }}</dt>
                    <dd v-if="b.publisher">{{ b.publisher }}</dd>
                    <dt>{{ $t('ui.totalBooks') }}</dt>
                    <dd>{{ $t('ui.summary', { n: b.available, total: b.stock }) }}</dd>
                </dl>
                <h3>{{ $t('ui.intro') }}</h3>
                <p>{{ b.introduction || $t('ui.noDescription') }}</p>
                <div class="form-foot">
                    <button class="btn" @click="dismiss">{{ $t('ui.close') }}</button>
                </div>
            </div>
            <form v-else @submit.prevent="submit">
                <template v-if="s.modalType === 'book'">
                    <label
                        >{{ $t('modal.book.name') }}<input class="field" name="title" v-model.trim="b.title" maxlength="255" required
                    /></label>
                    <div class="pair">
                        <label
                            >{{ $t('modal.book.author')
                            }}<input name="author" class="field" v-model.trim="b.author" maxlength="255" required
                        /></label>
                        <label>ISBN<input class="field" name="isbn" v-model.trim="b.isbn" maxlength="255" required /></label>
                        <label>{{ $t('ui.subject') }}<input class="field" v-model.trim="b.category" maxlength="255" /></label>
                        <label>{{ $t('ui.publisher') }}<input class="field" v-model.trim="b.publisher" maxlength="255" /></label>
                        <label
                            >{{ $t('modal.book.stock')
                            }}<input
                                name="stock"
                                type="number"
                                class="field"
                                v-model.number="b.stock"
                                min="0"
                                :max="b.id ? undefined : 10000"
                                step="1"
                                :readonly="!!b.id"
                                required
                        /></label>
                        <label
                            >{{ $t('ui.price')
                            }}<input type="number" class="field" min="0" max="99999999.99" step="0.01" v-model.number="b.price"
                        /></label>
                    </div>
                    <p class="note">{{ $t(b.id ? 'ui.bookHelp' : 'ui.stockHelp') }}</p>
                    <label>{{ $t('ui.intro') }}<textarea class="field" v-model="b.introduction" maxlength="2048" rows="3" /></label>
                    <label
                        >{{ $t('modal.book.cover')
                        }}<input type="text" class="field" v-model.trim="b.cover" maxlength="255" placeholder="/assets/cover.png"
                    /></label>
                </template>
                <template v-else-if="s.modalType === 'user'">
                    <label
                        >{{ $t('modal.user.username')
                        }}<input
                            class="field"
                            name="username"
                            :readonly="!!u.id"
                            v-model.trim="u.username"
                            maxlength="255"
                            autocomplete="off"
                            required
                    /></label>
                    <p v-if="u.id" class="note">{{ $t(limited ? 'ui.limited' : 'ui.immutable') }}</p>
                    <label>{{ $t('modal.user.name') }}<input class="field" v-model.trim="u.name" maxlength="255" required /></label>
                    <label
                        >{{ $t('modal.user.email')
                        }}<input class="field" type="email" v-model.trim="u.email" :disabled="limited" maxlength="255"
                    /></label>
                    <label
                        >{{ $t('modal.user.role') }}
                        <select class="field" v-model="u.role" :disabled="limited || u.id === s.currentUser?.id">
                            <option value="user">{{ $t('role.user') }}</option>
                            <option value="admin">{{ $t('role.admin') }}</option>
                            <option value="superadmin">{{ $t('role.superadmin') }}</option>
                        </select>
                    </label>
                    <label v-if="!limited"
                        >{{ $t(u.id ? 'auth.newPassword' : 'modal.user.initPwd') }}
                        <input
                            type="password"
                            class="field"
                            v-model="u.password"
                            :placeholder="u.id ? $t('modal.user.pwdHint') : ''"
                            autocomplete="new-password"
                            :required="!u.id"
                        />
                    </label>
                </template>
                <template v-else-if="s.modalType === 'importBooks'">
                    <p>{{ $t('ui.importHelp') }}</p>
                    <label class="file-choice"
                        >{{ $t('ui.chooseFile') }}
                        <input type="file" accept=".xlsx" @change="s.handleFileSelect" required />
                    </label>
                    <p class="note">{{ $t('ui.importLimit') }}</p>
                    <div v-if="s.importResults.errors.length" class="error-msg" role="alert">
                        <b>{{ $t('ui.uploadFailed') }}</b>
                        <ul>
                            <li v-for="(message, index) in s.importResults.errors" :key="index">{{ message }}</li>
                        </ul>
                    </div>
                </template>
                <template v-else-if="s.modalType === 'password'">
                    <p class="note">{{ $t('ui.passwordNote') }}</p>
                    <label
                        >{{ $t('modal.password.old')
                        }}<input
                            type="password"
                            class="field"
                            v-model="s.passwordForm.oldPassword"
                            required
                            autocomplete="current-password"
                    /></label>
                    <label
                        >{{ $t('modal.password.new')
                        }}<input type="password" class="field" v-model="s.passwordForm.newPassword" required autocomplete="new-password"
                    /></label>
                    <label
                        >{{ $t('modal.password.confirm')
                        }}<input
                            type="password"
                            class="field"
                            v-model="s.passwordForm.confirmPassword"
                            required
                            autocomplete="new-password"
                    /></label>
                </template>
                <p v-if="s.bookConflict" data-book-conflict role="alert" class="error-msg" tabindex="-1">{{ $t('ui.bookChanged') }}</p>
                <div class="form-foot">
                    <button type="button" class="btn secondary" :disabled="s.isLoading" @click="dismiss">{{ $t('common.cancel') }}</button>
                    <button
                        type="submit"
                        class="btn"
                        :disabled="s.isLoading || s.bookConflict || (s.modalType === 'importBooks' && !s.selectedFile)"
                    >
                        {{ $t(s.isLoading ? 'ui.loading' : s.modalType === 'importBooks' ? 'modal.importBooks.upload' : 'common.save') }}
                    </button>
                </div>
            </form>
        </section>
    </div>
</template>
<script setup lang="ts">
import { ref, computed, watch, nextTick } from 'vue'
import { useLms } from '../lms'
import BookCover from './ui/BookCover.vue'
const s = useLms()
const b = s.currentBook
const u = s.currentUserForm
const limited = computed(() => u.id && s.getUserById(u.id)?.verified === false)
const title = computed(
    () =>
        ({
            user: u.id ? 'modal.user.titleEdit' : 'modal.user.titleAdd',
            book: b.id ? 'modal.book.titleEdit' : 'modal.book.titleAdd',
            password: 'modal.password.title',
            importBooks: 'modal.importBooks.title',
            details: 'ui.bookMeta'
        })[s.modalType]
)
const panel = ref<HTMLElement | null>(null)
watch(
    () => s.bookConflict,
    async (stale) => {
        if (stale) {
            await nextTick()
            panel.value?.querySelector<HTMLElement>('[data-book-conflict]')?.focus()
        }
    }
)
let previous: HTMLElement | null
watch(
    () => s.isModalOpen,
    async (open) => {
        if (open) previous = document.activeElement as HTMLElement
        await nextTick()
        if (open) (panel.value?.querySelector<HTMLElement>('input:not([readonly]):not([disabled])') || panel.value)?.focus()
        else previous?.focus()
    }
)
function trap(event: KeyboardEvent) {
    const items = panel.value?.querySelectorAll<HTMLElement>('button:not([disabled]),input:not([disabled]),select:not([disabled]),textarea')
    if (!items?.length) return
    const [first, last] = [items[0], items[items.length - 1]]
    if (
        (event.shiftKey && (document.activeElement === first || document.activeElement === panel.value)) ||
        (!event.shiftKey && document.activeElement === last)
    ) {
        event.preventDefault()
        ;(event.shiftKey ? last : first).focus()
    }
}
function dismiss() {
    if (!s.isLoading) s.closeModal()
}
function submit() {
    const action = { user: s.handleSaveUser, book: s.handleSaveBook, password: s.handleChangePassword, importBooks: s.handleUploadBooks }[
        s.modalType
    ]
    if (action && !s.isLoading) void action()
}
</script>

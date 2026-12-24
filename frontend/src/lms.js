import { ref, reactive, computed, watch, onScopeDispose, toRaw } from 'vue'
import { defineStore } from 'pinia'
import { api } from './api/http.js'
import { endSession, publicUser, sessionPersistence, sessionSignal } from './api/session.js'
import { useQueries, useSearchPage } from './api/queries.js'
import { useCirculation } from './api/circulation.js'
import { getCleanRole, getRoleName, isOverdue, statusLabel } from './utils/helpers.js'
import { t as translate } from './i18n'

function replaceForm(target, values) {
    for (const key of Object.keys(target)) {
        if (!Object.hasOwn(values, key)) delete target[key]
    }
    Object.assign(target, values)
}

export const useLms = defineStore(
    'lms',
    () => {
        const currentUser = ref(null)
        const loginForm = reactive({ username: '', password: '' })
        const loginError = ref('')
        const currentPage = ref('dashboard')
        const isSidebarOpen = ref(true)
        const toasts = ref([])
        const isLoading = ref(false)
        const downloading = ref(false)

        const loggedIn = computed(() => !!currentUser.value)
        const role = computed(() => getCleanRole(currentUser.value?.role))
        const isSuperAdmin = computed(() => role.value === 'superadmin')
        const isAdmin = computed(() => role.value === 'admin' || isSuperAdmin.value)
        const popularBooks = ref([])
        const activeUsers = ref([])
        const categoryStats = ref([])
        const peakTimeStats = ref([])
        const overdueUsers = ref([])
        const stagnantBooks = ref([])
        const lowStockBooks = ref([])
        const auditLogs = ref([])
        const auditLogPage = ref(0)
        const auditLogTotalPages = ref(1)

        const isModalOpen = ref(false)
        const modalType = ref('')
        // 表单数据
        const defaultBook = {
            id: null,
            title: '',
            author: '',
            isbn: '',
            stock: 1,
            available: 1,
            cover: '',
            category: '',
            publisher: '',
            price: null,
            introduction: ''
        }
        const currentBook = reactive({ ...defaultBook })
        const bookConflict = ref(false)
        const currentUserForm = reactive({ id: null, username: '', name: '', email: '', role: 'user', password: '' })
        const registerForm = reactive({ username: '', name: '', password: '', confirmPassword: '', email: '' })
        const resetForm = reactive({ email: '', code: '', newPassword: '', codeSent: false })
        const profileForm = reactive({ name: '' })
        const passwordForm = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })

        // 临时流程状态
        const isRegistering = ref(false)
        const isVerificationStep = ref(false)
        const isForgotPassword = ref(false)
        const verificationCode = ref('')
        const registerError = ref('')
        const usernameToVerify = ref('')
        const selectedFile = ref(null)
        const importResults = reactive({ success: 0, failed: 0, errors: [] })
        const chartColors = ['#194b7c', '#698da8', '#b5813c', '#657662', '#885342', '#485369']

        const forms = [loginForm, currentBook, currentUserForm, registerForm, resetForm, profileForm, passwordForm, importResults]
        const defaults = new Map(forms.map((form) => [form, structuredClone(toRaw(form))]))
        const resetFormValues = (form) => replaceForm(form, structuredClone(defaults.get(form)))

        let toastId = 0
        const timers = new Set()
        const showMessage = (title, text = '', type = 'success') => {
            const id = toastId++
            toasts.value.push({ id, title, text, type })
            const timer = setTimeout(() => {
                timers.delete(timer)
                toasts.value = toasts.value.filter((toast) => toast.id !== id)
            }, 3000)
            timers.add(timer)
        }
        function clearToasts() {
            timers.forEach((timer) => clearTimeout(timer))
            timers.clear()
            toasts.value = []
        }
        onScopeDispose(clearToasts)
        const apiErrorMessage = (e) => {
            const serverMsg = e?.response?.data?.message
            if (typeof serverMsg === 'string' && serverMsg.trim()) return serverMsg
            const status = e?.response?.status
            if (status === 400) return translate('toast.badRequest')
            if (status === 401) return translate('toast.unauthorized')
            if (status === 403) return translate('toast.forbidden')
            if (status === 404) return translate('toast.notFound')
            if (status === 409) return translate('toast.conflict')
            if (status === 429) return translate('auth.tooManyAttempts')
            if (status >= 500) return translate('toast.serverError')
            return translate('toast.networkError')
        }

        const showError = (e) => showMessage(translate('toast.failed'), apiErrorMessage(e), 'error')

        const queries = useQueries(currentPage, apiErrorMessage)
        const catalog = useSearchPage(queries, 'books', '/api/books/search', loggedIn)
        const directory = useSearchPage(queries, 'manageUsers', '/api/users/search', isSuperAdmin, (row) => ({
            ...row,
            role: getCleanRole(row.role)
        }))
        const refreshBooks = () => catalog.load(catalog.page.value)
        const refreshUsers = () => directory.load(directory.page.value)
        const clearBookSearch = () => {
            catalog.query.value = catalog.category.value = ''
            catalog.sort.value = 'id,asc'
            return catalog.load(0)
        }
        const circulation = useCirculation({ currentUser, isAdmin, queries, refreshBooks, showMessage, showError })
        const clearErrors = () => {
            loginError.value = registerError.value = ''
        }
        const closeModal = () => {
            isModalOpen.value = false
            bookConflict.value = false
            modalType.value = ''
            selectedFile.value = null
            for (const form of [currentBook, currentUserForm, passwordForm, importResults]) resetFormValues(form)
        }
        const openBookModal = (book) => {
            if (!isAdmin.value) return
            closeModal()
            if (book) Object.assign(currentBook, book)
            modalType.value = 'book'
            isModalOpen.value = true
        }
        const openUserModal = (user) => {
            if (!isSuperAdmin.value || user?.disabled) return
            closeModal()
            if (user) Object.assign(currentUserForm, publicUser(user))
            modalType.value = 'user'
            isModalOpen.value = true
        }
        const handleFileSelect = (event) => {
            if (!isAdmin.value) return
            resetFormValues(importResults)
            const file = event.target.files[0]
            selectedFile.value = null
            if (!file) return
            if (!/\.xlsx$/i.test(file.name) || file.size > 5 * 1024 * 1024 || !file.size) {
                event.target.value = ''
                showMessage(translate('toast.failed'), translate('ui.invalidFile'), 'error')
                return
            }
            selectedFile.value = file
        }

        const getBookById = (id) => catalog.rows.value.find((book) => book.id === id)
        const getUserById = (id) => directory.rows.value.find((user) => user.id === id)
        const pieChartStyle = computed(() => {
            if (!categoryStats.value.length) return 'gray'
            const total = categoryStats.value.reduce((acc, cur) => acc + cur.count, 0)
            let currentAngle = 0
            const segments = categoryStats.value.map((cat, i) => {
                const start = currentAngle
                const end = currentAngle + (cat.count / total) * 360
                currentAngle = end
                return `${chartColors[i % chartColors.length]} ${start}deg ${end}deg`
            })
            return `conic-gradient(${segments.join(', ')})`
        })

        const charts = {
            '/api/records/analysis/popular-books': popularBooks,
            '/api/records/analysis/active-users': activeUsers,
            '/api/books/analysis/categories': categoryStats,
            '/api/records/analysis/peak-times': peakTimeStats,
            '/api/records/analysis/overdue-users': overdueUsers,
            '/api/books/analysis/stagnant-books': stagnantBooks
        }
        const fetchAuditLogs = async (page = 0) => {
            if (!isSuperAdmin.value) return false
            return queries.read(
                'auditLogs',
                () => api.get(`/api/audit-logs?page=${page}&size=20`),
                (data) => {
                    auditLogs.value = data.content || []
                    auditLogPage.value = data.number ?? 0
                    auditLogTotalPages.value = Math.max(data.totalPages ?? 1, 1)
                }
            )
        }

        // 只加载当前页面需要的辅助数据，避免路由监听与首次挂载重复请求。
        function loadPage(page) {
            if (!isAdmin.value || queries.pending(page)) return
            if (page === 'dashboard') {
                void queries.read(
                    page,
                    () => api.get('/api/books/low-stock'),
                    (data) => (lowStockBooks.value = data)
                )
            } else if (page === 'analysis') {
                for (const [url, rows] of Object.entries(charts)) {
                    const key = `analysis/${url}`
                    if (!queries.pending(key))
                        void queries.read(
                            key,
                            () => api.get(url),
                            (data) => (rows.value = data)
                        )
                }
            } else if (page === 'manageUsers' && isSuperAdmin.value) {
                void refreshUsers()
            } else if (page === 'auditLogs' && isSuperAdmin.value) {
                void fetchAuditLogs()
            }
        }
        watch(currentPage, (page) => loadPage(page), { flush: 'sync' })

        const fetchAllData = async () => {
            if (!loggedIn.value) return false
            const core = [refreshBooks(), circulation.loadRecords()]
            loadPage(currentPage.value)
            return (await Promise.all(core)).every(Boolean)
        }

        function resetState() {
            currentUser.value = null
            isLoading.value = circulation.circulationBusy.value = downloading.value = false
            isSidebarOpen.value = true
            currentPage.value = 'dashboard'
            isForgotPassword.value = isRegistering.value = isVerificationStep.value = false
            usernameToVerify.value = verificationCode.value = ''
            clearToasts()
            clearErrors()
            closeModal()
            forms.forEach(resetFormValues)
            queries.reset()
            catalog.reset()
            directory.reset()
            circulation.borrowRecords.value = []
            for (const rows of Object.values(charts)) rows.value = []
            lowStockBooks.value = []
            auditLogs.value = []
            auditLogPage.value = 0
            auditLogTotalPages.value = 1
        }
        watch(sessionSignal, resetState, { flush: 'sync' })
        watch(currentUser, (user) => (profileForm.name = user?.name || ''), { flush: 'sync' })

        // 回填、错误提示、解除提交锁都限于发起请求的会话。
        async function formRequest(request, onSuccess, onError = showError) {
            if (isLoading.value) return false
            const signal = sessionSignal()
            isLoading.value = true
            try {
                const response = await request()
                if (signal.aborted) return false
                await onSuccess(response)
                return true
            } catch (error) {
                if (!signal.aborted) onError(error)
                return false
            } finally {
                if (!signal.aborted) isLoading.value = false
            }
        }

        const handleLogin = () => {
            const credentials = { ...loginForm }
            loginError.value = ''
            return formRequest(
                () => api.post('/login', credentials),
                ({ data }) => {
                    if (!data?.token || data.user?.id == null) throw new Error('Incomplete login response')
                    endSession()
                    localStorage.setItem('token', data.token)
                    if (data.refreshToken) localStorage.setItem('refreshToken', data.refreshToken)
                    currentUser.value = publicUser(data.user)
                    showMessage(translate('toast.welcome'), currentUser.value.name, 'announcement')
                    return fetchAllData()
                },
                (error) => {
                    const msg = error.response?.data?.message || ''
                    if (msg.includes('停用')) loginError.value = translate('ui.disabledLogin')
                    else if (msg.includes('激活')) {
                        loginError.value = translate('auth.notActivated')
                        usernameToVerify.value = credentials.username
                        isRegistering.value = isVerificationStep.value = true
                    } else if (msg.includes('锁定')) loginError.value = translate('auth.locked')
                    else if (msg.includes('频繁') || error.response?.status === 429) loginError.value = translate('auth.tooManyAttempts')
                    else if (!error.response || error.response.status >= 500) loginError.value = apiErrorMessage(error)
                    else loginError.value = translate('auth.badCredentials')
                }
            )
        }

        const handleLogout = async () => {
            let revoke
            try {
                revoke = api.post('/api/auth/logout', { refreshToken: localStorage.getItem('refreshToken') })
            } finally {
                endSession()
            }
            try {
                await revoke
            } catch {
                // 即使离线，本地终端也已清空。
            }
        }

        const handleRegister = () => {
            registerError.value = ''
            if (registerForm.password !== registerForm.confirmPassword) {
                registerError.value = translate('auth.pwdMismatch')
                return
            }
            const form = { ...registerForm }
            return formRequest(
                () => api.post('/register', form),
                () => {
                    usernameToVerify.value = form.username
                    registerForm.password = registerForm.confirmPassword = ''
                    isVerificationStep.value = true
                },
                (error) => (registerError.value = error.response?.data?.message || translate('auth.registerFailed'))
            )
        }

        const handleVerification = () =>
            formRequest(
                () => api.post('/register/verify', { username: usernameToVerify.value, code: verificationCode.value }),
                () => {
                    isRegistering.value = isVerificationStep.value = false
                    verificationCode.value = usernameToVerify.value = ''
                    resetFormValues(registerForm)
                    showMessage(translate('toast.activateOk'))
                },
                (error) => (registerError.value = error.response?.data?.message || translate('auth.wrongCode'))
            )

        const handleForgotPassword = () =>
            formRequest(
                () => api.post('/forgot-password', { email: resetForm.email }),
                () => {
                    resetForm.codeSent = true
                    showMessage(translate('toast.success'), translate('ui.mailRequest'))
                }
            )
        const handleResetPassword = () => {
            if (!resetForm.code || !resetForm.newPassword) {
                showMessage(translate('toast.failed'), translate('auth.codeAndPwdRequired'), 'error')
                return
            }
            return formRequest(
                () => api.post('/reset-password', { ...resetForm }),
                () => {
                    endSession()
                    showMessage(translate('toast.success'), translate('toast.pwdResetOk'))
                }
            )
        }

        const handleUpdateProfile = () => {
            if (!loggedIn.value) return
            const name = profileForm.name
            return formRequest(
                () => api.put('/api/profile/me', { name }),
                (response) => {
                    currentUser.value = { ...currentUser.value, name: response?.data?.name ?? name }
                    showMessage(translate('toast.success'), translate('toast.updated'))
                }
            )
        }

        const handleChangePassword = () => {
            if (!loggedIn.value) return
            const { oldPassword, newPassword, confirmPassword } = passwordForm
            if (newPassword !== confirmPassword || !oldPassword || !newPassword) {
                const key = newPassword !== confirmPassword ? 'modal.password.mismatch' : 'modal.password.required'
                showMessage(translate('toast.failed'), translate(key), 'error')
                return
            }
            return formRequest(
                () => api.put('/api/profile/change-password', { oldPassword, newPassword }),
                () => {
                    endSession()
                    showMessage(translate('toast.success'), translate('toast.pwdChanged'))
                }
            )
        }

        const saved = (key, refresh) => {
            closeModal()
            showMessage(translate('toast.success'), translate(key))
            return refresh()
        }
        const handleDeleteBook = (book) => {
            if (!isAdmin.value || !confirm(translate('common.deleteConfirm', { title: book.title }))) return
            return formRequest(
                () => api.delete(`/api/books/${book.id}`),
                () => saved('toast.deleted', refreshBooks)
            )
        }
        const handleDeleteUser = (user) => {
            if (
                !isSuperAdmin.value ||
                user.id === currentUser.value?.id ||
                user.disabled ||
                !confirm(translate('common.disableUserConfirm', { name: user.username }))
            )
                return
            return formRequest(
                () => api.delete(`/api/users/${user.id}`),
                () => saved('toast.userDisabled', () => Promise.all([refreshUsers(), circulation.loadRecords(), refreshBooks()]))
            )
        }
        const handleSaveBook = () => {
            if (!isAdmin.value || bookConflict.value) return
            const book = { ...currentBook }
            if (book.price === '') book.price = null
            if (!book.id) book.available = book.stock
            return formRequest(
                () => (book.id ? api.put(`/api/books/${book.id}`, book) : api.post('/api/books', book)),
                () => saved('toast.saved', refreshBooks),
                (error) => {
                    if (book.id && error.response?.status === 409 && error.response.data?.code === 'STALE_BOOK') {
                        // Keep the draft intact. The catalog refresh may remove or reorder this row.
                        if (modalType.value === 'book' && currentBook.id === book.id) bookConflict.value = true
                        void refreshBooks()
                    } else showError(error)
                }
            )
        }
        const handleSaveUser = () => {
            if (!isSuperAdmin.value) return
            const user = { ...currentUserForm }
            if (!user.password) delete user.password
            if (user.id) {
                const original = getUserById(user.id)
                if (!original || original.disabled) return showError({ response: { status: 409 } })
                user.username = original.username
                if (original.verified === false) {
                    delete user.password
                    delete user.role
                    delete user.email
                }
            }
            return formRequest(
                () => (user.id ? api.put(`/api/users/${user.id}`, user) : api.post('/api/users', user)),
                () => saved('toast.saved', refreshUsers)
            )
        }
        const handleUploadBooks = () => {
            if (!isAdmin.value || !selectedFile.value) return
            const body = new FormData()
            body.append('file', selectedFile.value)
            return formRequest(
                () => api.post('/api/books/upload', body),
                ({ data }) => {
                    Object.assign(importResults, data)
                    if (!importResults.failed) {
                        showMessage(translate('toast.success'), translate('ui.imported', { n: importResults.success }))
                        closeModal()
                    }
                    return refreshBooks()
                },
                (error) => {
                    const data = error.response?.data
                    if (Array.isArray(data?.errors)) {
                        Object.assign(importResults, { success: 0, failed: data.failed || data.errors.length, errors: data.errors })
                    } else showError(error)
                }
            )
        }

        const handleDownload = async (url, filename, selection = null) => {
            if (!loggedIn.value || downloading.value) return false
            const signal = sessionSignal()
            downloading.value = true
            try {
                const { data } = selection
                    ? await api.post(url, selection, { responseType: 'blob' })
                    : await api.get(url, { responseType: 'blob' })
                if (signal.aborted) return false
                const link = document.createElement('a')
                const objectURL = URL.createObjectURL(data)
                try {
                    link.href = objectURL
                    link.download = filename
                    document.body.appendChild(link)
                    link.click()
                } finally {
                    link.remove()
                    setTimeout(() => URL.revokeObjectURL(objectURL), 0)
                }
                // Native download UI already confirms the action. Keep the live announcement without covering the next row.
                showMessage(translate('toast.downloadStarted'), '', 'announcement')
                return true
            } catch (error) {
                if (!signal.aborted) {
                    const message = selection && error.response?.status === 409 ? 'ui.selectionChanged' : 'toast.exportFailed'
                    showMessage(translate('toast.failed'), translate(message), 'error')
                }
                return false
            } finally {
                if (!signal.aborted) downloading.value = false
            }
        }
        const handleExportExcel = (selection = null) => handleDownload('/api/records/export/excel', 'records.xlsx', selection)
        const handleExportAnalysis = (part, name) => isAdmin.value && handleDownload(`/api/analysis/export/${part}`, name)
        // 计算属性
        const visiblePages = computed(() => {
            const all = [
                { id: 'dashboard', titleKey: 'page.dashboard', icon: 'grid-outline', roles: ['user', 'admin', 'superadmin'] },
                { id: 'manageBooks', titleKey: 'page.manageBooks', icon: 'library-outline', roles: ['user', 'admin', 'superadmin'] },
                { id: 'records', titleKey: 'page.records', icon: 'reader-outline', roles: ['user', 'admin', 'superadmin'] },
                { id: 'manageBorrow', titleKey: 'page.manageBorrow', icon: 'swap-horizontal-outline', roles: ['admin', 'superadmin'] },
                { id: 'analysis', titleKey: 'page.analysis', icon: 'stats-chart-outline', roles: ['admin', 'superadmin'] },
                { id: 'manageUsers', titleKey: 'page.manageUsers', icon: 'people-outline', roles: ['superadmin'] },
                { id: 'auditLogs', titleKey: 'page.auditLogs', icon: 'shield-checkmark-outline', roles: ['superadmin'] },
                { id: 'profile', titleKey: 'page.profile', icon: 'person-outline', roles: ['user', 'admin', 'superadmin'] }
            ]
            return all.filter((p) => p.roles.includes(role.value))
        })
        const currentPageTitle = computed(() => visiblePages.value.find((p) => p.id === currentPage.value)?.titleKey || 'app.title')

        return {
            currentUser,
            loginForm,
            loginError,
            currentPage,
            isSidebarOpen,
            isLoading,
            toasts,
            loadError: queries.loadError,
            isRegistering,
            isVerificationStep,
            isForgotPassword,
            registerForm,
            verificationCode,
            usernameToVerify,
            registerError,
            resetForm,
            profileForm,
            passwordForm,
            ...circulation,
            readingErrors: queries.errors,
            books: catalog.rows,
            filteredBooks: computed(() => catalog.rows.value),
            bookSearchQuery: catalog.query,
            bookSort: catalog.sort,
            bookCategory: catalog.category,
            loadingBooks: catalog.loading,
            loadingRecords: computed(() => queries.pending('records')),
            loadingLowStock: computed(() => queries.pending('dashboard')),
            bookPage: catalog.page,
            bookTotalPages: catalog.totalPages,
            bookTotalElements: catalog.totalElements,
            totalBookCount: catalog.unfilteredTotal,
            users: directory.rows,
            filteredUsers: computed(() => directory.rows.value),
            userSearchQuery: directory.query,
            userPage: directory.page,
            userTotalPages: directory.totalPages,
            userTotalElements: directory.totalElements,
            popularBooks,
            activeUsers,
            categoryStats,
            peakTimeStats,
            overdueUsers,
            stagnantBooks,
            lowStockBooks,
            auditLogs,
            auditLogPage,
            auditLogTotalPages,
            isModalOpen,
            modalType,
            currentBook,
            bookConflict,
            currentUserForm,
            selectedFile,
            importResults,
            visiblePages,
            currentPageTitle,
            pieChartStyle,
            chartColors,
            isAdmin,
            isSuperAdmin,
            downloading,
            handleLogin,
            handleRegister,
            handleVerification,
            handleForgotPassword,
            handleResetPassword,
            handleLogout,
            handleSaveBook,
            handleDeleteBook,
            handleSaveUser,
            handleDeleteUser,
            handleUploadBooks,
            handleExportExcel,
            handleExportAnalysis,
            handleUpdateProfile,
            handleChangePassword,
            fetchAllData,
            fetchAuditLogs,
            loadBooks: catalog.load,
            loadUsers: directory.load,
            getCleanRole,
            getRoleName,
            isOverdue,
            statusLabel,
            getBookById,
            getUserById,
            closeModal,
            openBookModal,
            openUserModal,
            handleFileSelect,
            clearBookSearch,
            clearErrors
        }
    },
    { persist: sessionPersistence }
)

import { shallowRef } from 'vue'
import { getCleanRole } from '../utils/helpers.js'

export const SESSION_KEY = 'lms-session'

// 每次登录和退出都更换信号。无法取消的异步任务在使用结果前也要检查原信号。
const controller = shallowRef(new AbortController())
export const sessionSignal = () => controller.value.signal

export function invalidateLocalSession() {
    const previous = controller.value
    controller.value = new AbortController()
    previous.abort()
}

export function endSession() {
    invalidateLocalSession()
    localStorage.removeItem(SESSION_KEY)
    localStorage.removeItem('token')
    localStorage.removeItem('refreshToken')
}

export function publicUser({ id, username, name, email, role }) {
    return { id, username, name, email, role: getCleanRole(role) }
}

// 持久化插件也会在清空后触发。此处避免重新生成空记录或覆盖其他标签页的新账号。
export const sessionPersistence = {
    key: SESSION_KEY,
    pick: ['currentUser'],
    storage: {
        getItem: (key) => (localStorage.getItem('token') ? localStorage.getItem(key) : null),
        setItem: (key, value) => {
            if (value && localStorage.getItem('token')) localStorage.setItem(key, value)
        }
    },
    serializer: {
        serialize: ({ currentUser }) => (currentUser ? JSON.stringify({ currentUser: publicUser(currentUser) }) : ''),
        deserialize: (value) => {
            const user = JSON.parse(value)?.currentUser
            return { currentUser: user?.id != null ? publicUser(user) : null }
        }
    }
}

if (typeof window !== 'undefined') {
    window.addEventListener('storage', ({ key, newValue }) => {
        if (key === null || (newValue === null && (key === SESSION_KEY || key === 'token'))) {
            invalidateLocalSession()
        }
    })
}

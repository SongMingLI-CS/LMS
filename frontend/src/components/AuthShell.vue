<template>
    <main class="sign-in">
        <header class="sign-heading">
            <div class="identity">
                <BrandMark />
                <h1>{{ $t('app.title') }}</h1>
                <span>{{ $t('ui.campus') }}</span>
            </div>
            <LangSwitch />
        </header>
        <section class="access">
            <img class="reading-hall" src="../assets/reading-hall.jpg" alt="" fetchpriority="high" />
            <div class="credentials" :aria-busy="s.isLoading">
                <div v-if="s.isVerificationStep" key="verify">
                    <h2>{{ $t('auth.verifyTitle') }}</h2>
                    <p class="heading-help">
                        {{ s.registerForm.email ? $t('auth.verifySent', { email: s.registerForm.email }) : $t('ui.verifyLogin') }}
                    </p>
                    <form @submit.prevent="s.handleVerification()">
                        <label
                            >{{ $t('auth.account') }}
                            <input
                                v-model.trim="s.usernameToVerify"
                                class="field"
                                autocomplete="username"
                                :placeholder="$t('ui.enterAccount')"
                                required
                            />
                        </label>
                        <label
                            >{{ $t('auth.emailCode') }}
                            <input
                                class="field code-field"
                                type="text"
                                v-model.trim="s.verificationCode"
                                inputmode="numeric"
                                autocomplete="one-time-code"
                                pattern="[0-9]{6}"
                                maxlength="6"
                                :placeholder="$t('auth.verifyPh')"
                                required
                            />
                        </label>
                        <p v-if="s.registerError" class="error-msg" role="alert">{{ s.registerError }}</p>
                        <button type="submit" class="btn wide" :disabled="s.isLoading">{{ $t('auth.activate') }}</button>
                        <button type="button" class="link" @click="switchMode('login')">{{ $t('ui.loginAgain') }}</button>
                    </form>
                </div>
                <div v-else-if="s.isRegistering" key="register">
                    <h2>{{ $t('auth.registerTitle') }}</h2>
                    <p class="heading-help">{{ $t('auth.registerSub') }}</p>
                    <form @submit.prevent="s.handleRegister()">
                        <div class="pair">
                            <label
                                >{{ $t('auth.studentNo')
                                }}<input
                                    class="field"
                                    type="text"
                                    autocomplete="username"
                                    v-model.trim="s.registerForm.username"
                                    :placeholder="$t('auth.studentNo')"
                                    required
                            /></label>
                            <label
                                >{{ $t('auth.name')
                                }}<input
                                    class="field"
                                    type="text"
                                    autocomplete="name"
                                    v-model.trim="s.registerForm.name"
                                    :placeholder="$t('auth.name')"
                                    required
                            /></label>
                        </div>
                        <label
                            >{{ $t('auth.schoolEmail')
                            }}<input
                                class="field"
                                type="email"
                                autocomplete="email"
                                v-model.trim="s.registerForm.email"
                                :placeholder="$t('auth.schoolEmail')"
                                required
                        /></label>
                        <label
                            >{{ $t('auth.setPassword')
                            }}<input
                                class="field"
                                type="password"
                                autocomplete="new-password"
                                v-model="s.registerForm.password"
                                :placeholder="$t('auth.setPassword')"
                                required
                        /></label>
                        <label
                            >{{ $t('auth.confirmPassword')
                            }}<input
                                class="field"
                                type="password"
                                autocomplete="new-password"
                                v-model="s.registerForm.confirmPassword"
                                :placeholder="$t('auth.confirmPassword')"
                                required
                        /></label>
                        <p v-if="s.registerError" class="error-msg" role="alert">{{ s.registerError }}</p>
                        <button class="btn wide" type="submit" :disabled="s.isLoading">{{ $t('auth.register') }}</button>
                        <button class="link" type="button" @click="switchMode('login')">{{ $t('ui.loginAgain') }}</button>
                    </form>
                </div>
                <div v-else-if="s.isForgotPassword" key="reset">
                    <h2>{{ $t('auth.resetTitle') }}</h2>
                    <p class="heading-help">{{ $t('ui.forgotHint') }}</p>
                    <form @submit.prevent="s.resetForm.codeSent ? s.handleResetPassword() : s.handleForgotPassword()">
                        <label
                            >{{ $t('auth.emailPh')
                            }}<input
                                type="email"
                                class="field"
                                autocomplete="email"
                                v-model.trim="s.resetForm.email"
                                :readonly="s.resetForm.codeSent"
                                :placeholder="$t('auth.emailPh')"
                                required
                        /></label>
                        <template v-if="s.resetForm.codeSent">
                            <label
                                >{{ $t('auth.emailCode')
                                }}<input
                                    type="text"
                                    class="field code-field"
                                    v-model.trim="s.resetForm.code"
                                    inputmode="numeric"
                                    maxlength="6"
                                    pattern="[0-9]{6}"
                                    autocomplete="one-time-code"
                                    required
                            /></label>
                            <label
                                >{{ $t('auth.newPassword')
                                }}<input
                                    type="password"
                                    class="field"
                                    v-model="s.resetForm.newPassword"
                                    autocomplete="new-password"
                                    required
                            /></label>
                        </template>
                        <button type="submit" class="btn wide" :disabled="s.isLoading">
                            {{ $t(s.resetForm.codeSent ? 'auth.doReset' : 'auth.sendCode') }}
                        </button>
                        <button type="button" class="link" @click="switchMode('login')">{{ $t('auth.cancelReset') }}</button>
                    </form>
                </div>
                <div v-else key="login">
                    <h2>{{ $t('auth.loginTitle') }}</h2>
                    <p class="heading-help">{{ $t('auth.loginSub') }}</p>
                    <form @submit.prevent="s.handleLogin()">
                        <div>
                            <label for="account">{{ $t('auth.account') }}</label>
                            <div class="input-wrap">
                                <ion-icon name="person-outline" />
                                <input
                                    id="account"
                                    name="username"
                                    v-model.trim="s.loginForm.username"
                                    type="text"
                                    autocomplete="username"
                                    autocapitalize="off"
                                    :placeholder="$t('auth.accountPh')"
                                    required
                                />
                            </div>
                        </div>
                        <div>
                            <div class="split-label">
                                <label for="password">{{ $t('auth.password') }}</label>
                                <a href="/forgot-password" @click.prevent="switchMode('reset')">{{ $t('auth.forgot') }}</a>
                            </div>
                            <div class="input-wrap">
                                <ion-icon name="lock-closed-outline" />
                                <input
                                    id="password"
                                    name="password"
                                    v-model="s.loginForm.password"
                                    :type="reveal ? 'text' : 'password'"
                                    autocomplete="current-password"
                                    :placeholder="$t('auth.passwordPh')"
                                    required
                                />
                                <button
                                    type="button"
                                    class="icon-btn"
                                    data-reveal
                                    :aria-label="$t(reveal ? 'ui.hide' : 'ui.show')"
                                    :aria-pressed="reveal"
                                    @click="reveal = !reveal"
                                >
                                    <ion-icon :name="reveal ? 'eye-off-outline' : 'eye-outline'" />
                                </button>
                            </div>
                        </div>
                        <p class="error-msg" role="alert" v-if="s.loginError">{{ s.loginError }}</p>
                        <button type="submit" class="btn sign-submit wide" :disabled="s.isLoading">
                            {{ $t(s.isLoading ? 'ui.loading' : 'auth.login') }}
                        </button>
                    </form>
                    <div class="auth-links">
                        <span
                            >{{ $t('auth.hasNoAccount') }}
                            <a href="/register" @click.prevent="switchMode('register')">{{ $t('auth.signup') }}</a></span
                        >
                        <a href="/register/verify" @click.prevent="switchMode('verify')">{{ $t('ui.verifyAccount') }}</a>
                    </div>
                </div>
            </div>
        </section>
        <footer>{{ $t('app.footer') }}</footer>
    </main>
</template>
<script setup lang="ts">
import { ref } from 'vue'
import { useLms } from '../lms'
import BrandMark from './ui/BrandMark.vue'
import LangSwitch from './ui/LangSwitch.vue'
const s = useLms()
const reveal = ref(false)
function switchMode(mode: 'login' | 'register' | 'verify' | 'reset') {
    if (s.isLoading) return
    s.clearErrors()
    reveal.value = false
    s.isForgotPassword = mode === 'reset'
    s.isRegistering = mode === 'register'
    s.isVerificationStep = mode === 'verify'
    s.loginForm.password = s.registerForm.password = s.registerForm.confirmPassword = ''
    s.verificationCode = ''
    s.usernameToVerify = s.loginForm.username
    if (mode === 'verify') s.registerForm.email = ''
    Object.assign(s.resetForm, { codeSent: false, email: '', code: '', newPassword: '' })
}
</script>

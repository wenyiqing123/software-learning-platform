<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ArrowRight, GraduationCap, LockKeyhole, Moon, Sun, UserRound } from '@lucide/vue'
import { learningApi } from '../api/client'
import ContentSwapStage from '../components/ContentSwapStage.vue'
import { useTheme } from '../composables/useTheme'

const router = useRouter()
const { isDark, toggleTheme } = useTheme()
const mode = ref<'login' | 'register'>('login')
const username = ref('')
const password = ref('')
const displayName = ref('')
const busy = ref(false)
const error = ref('')

async function submit() {
  error.value = ''
  busy.value = true
  try {
    const result = mode.value === 'login'
      ? await learningApi.login({ username: username.value.trim(), password: password.value })
      : await learningApi.register({ username: username.value.trim(), password: password.value, displayName: displayName.value.trim() })
    localStorage.setItem('slp-access-token', result.accessToken)
    localStorage.setItem('slp-refresh-token', result.refreshToken)
    localStorage.setItem('slp-user-name', result.user.displayName)
    localStorage.setItem('slp-user-role', result.user.role)
    if (typeof result.user?.id === 'number' && Number.isFinite(result.user.id)) {
      localStorage.setItem('slp-user-id', String(result.user.id))
    } else {
      localStorage.removeItem('slp-user-id')
    }
    window.dispatchEvent(new Event('session:changed'))
    router.replace(result.user.role === 'ADMIN' ? '/teaching-dashboard' : '/dashboard')
  } catch (cause) {
    const response = (cause as { response?: { data?: { detail?: string | Array<{ msg?: string }>; message?: string } } }).response
    const rawDetail = response?.data?.detail
    const arrayDetail = Array.isArray(rawDetail) && typeof rawDetail[0]?.msg === 'string' ? rawDetail[0].msg : ''
    error.value = (typeof rawDetail === 'string' ? rawDetail : arrayDetail) || response?.data?.message || '暂时无法连接账户服务，请确认后端已经启动。'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <main class="login-page">
    <section class="login-intro" aria-label="平台介绍">
      <a class="brand login-brand" href="/"><span class="brand-mark" aria-hidden="true"><GraduationCap :size="21" /></span><span><strong>知序</strong><small>多学科智能学习平台</small></span></a>
      <div class="login-intro-copy"><p class="eyebrow">KNOWLEDGE-GUIDED LEARNING</p><h1>把知识关系，变成下一步学习。</h1><p>围绕多学科课程体系，将课程阅读、知识图谱、题库练习与 AI 助教组织成一条可追踪的学习路径。</p></div>
      <div class="login-route" aria-label="学习闭环"><span><b>01</b>理解课程</span><i aria-hidden="true"></i><span><b>02</b>连接知识</span><i aria-hidden="true"></i><span><b>03</b>验证掌握</span></div>
      <small class="login-boundary">基于真实课程材料与图谱证据，服务不可用时会明确提示，不以示例数据代替。</small>
    </section>
    <section class="login-panel" aria-labelledby="login-title">
      <p class="eyebrow">多学科 · 课程学习空间</p>
      <ContentSwapStage
        :swap-key="mode"
        :order="['login', 'register']"
        variant="slide"
      >
        <h2 id="login-title">{{ mode === 'login' ? '欢迎回来' : '创建学习账户' }}</h2>
        <p class="login-subtitle">{{ mode === 'login' ? '继续你的课程、图谱与练习记录。' : '注册后即可保存个人学习进度与答题记录。' }}</p>
      </ContentSwapStage>
      <form class="login-form" @submit.prevent="submit">
        <div
          class="login-field-collapse"
          :class="{ 'is-expanded': mode === 'register' }"
          :aria-hidden="mode !== 'register' ? 'true' : undefined"
          :inert="mode !== 'register' ? true : undefined"
        >
          <div class="login-field-collapse-inner">
            <label class="login-field form-field"><span class="form-label">显示名称<span class="form-required" aria-hidden="true">*</span></span><div><UserRound :size="17" aria-hidden="true" /><input v-model="displayName" :required="mode === 'register'" :disabled="mode !== 'register'" maxlength="80" autocomplete="nickname" :aria-invalid="Boolean(error)" :aria-describedby="error ? 'login-error-alert' : undefined" placeholder="你的称呼" /></div></label>
          </div>
        </div>
        <label class="login-field form-field"><span class="form-label">用户名<span class="form-required" aria-hidden="true">*</span></span><div><UserRound :size="17" aria-hidden="true" /><input v-model="username" required minlength="3" maxlength="60" autocomplete="username" autocapitalize="off" spellcheck="false" :aria-invalid="Boolean(error)" :aria-describedby="error ? 'login-error-alert' : undefined" placeholder="3–60 位用户名" /></div></label>
        <label class="login-field form-field"><span class="form-label">密码<span class="form-required" aria-hidden="true">*</span></span><div><LockKeyhole :size="17" aria-hidden="true" /><input v-model="password" required :minlength="mode === 'register' ? 8 : 1" maxlength="72" :autocomplete="mode === 'login' ? 'current-password' : 'new-password'" spellcheck="false" :aria-invalid="Boolean(error)" :aria-describedby="error ? 'login-error-alert' : undefined" type="password" :placeholder="mode === 'register' ? '至少 8 位' : '输入密码'" /></div></label>
        <div class="form-error-slot" :class="{ 'is-visible': Boolean(error) }" aria-live="polite">
          <div class="form-error-inner">
            <p v-if="error" id="login-error-alert" class="login-error form-error-banner" role="alert">{{ error }}</p>
          </div>
        </div>
        <button class="button button-dark login-submit" type="submit" :disabled="busy"><span v-if="busy" class="button-spinner" aria-hidden="true"></span><span>{{ busy ? '正在连接学习空间' : mode === 'login' ? '登录学习平台' : '创建账户' }}</span><ArrowRight :size="17" aria-hidden="true" /></button>
      </form>
      <p class="login-switch">{{ mode === 'login' ? '还没有学习账户？' : '已经注册过？' }} <button type="button" @click="mode = mode === 'login' ? 'register' : 'login'; error = ''">{{ mode === 'login' ? '立即注册' : '返回登录' }}</button></p>
      <div class="login-panel-foot">
        <small class="login-footnote">账户信息仅用于保存你的学习进度、练习和评估记录。</small>
        <button
          type="button"
          class="login-theme-toggle"
          data-testid="login-theme-toggle"
          :aria-pressed="isDark"
          :aria-label="isDark ? '切换到浅色模式' : '切换到深色护眼模式'"
          @click="toggleTheme()"
        >
          <Sun v-if="isDark" :size="14" aria-hidden="true" />
          <Moon v-else :size="14" aria-hidden="true" />
          <span>{{ isDark ? '浅色模式' : '深色护眼' }}</span>
        </button>
      </div>
    </section>
  </main>
</template>

<style scoped>
.login-page{min-height:100dvh;display:grid;grid-template-columns:minmax(0,1fr) minmax(380px,440px);gap:clamp(28px,6vw,88px);align-items:center;padding:clamp(28px,6vw,80px) clamp(24px,8vw,112px);background:var(--surface-soft)}
.login-intro{min-width:0;max-width:690px;display:grid;gap:clamp(32px,6vh,64px);padding:12px}
.login-brand{padding:0}
.login-intro-copy{max-width:620px;min-width:0;overflow-wrap:anywhere}
.login-intro-copy h1{max-width:600px;margin:14px 0 18px;color:var(--text);font-size:40px;line-height:1.2;text-wrap:balance}
.login-intro-copy>p:not(.eyebrow){max-width:52ch;margin:0;color:var(--text-muted);font-size:var(--fs-reading);line-height:1.75}
.login-route{display:flex;flex-wrap:wrap;align-items:center;gap:16px;color:var(--text-muted);font-size:var(--fs-caption)}
.login-route span{display:inline-flex;align-items:center;gap:8px;white-space:nowrap}
.login-route b{color:var(--accent-strong);font-size:var(--fs-caption);font-variant-numeric:tabular-nums}
.login-route i{width:38px;height:1px;background:var(--border-default)}
.login-boundary{max-width:58ch;color:var(--text-subtle);font-size:var(--fs-caption);line-height:1.65}
.login-panel{width:100%;min-width:0;padding:32px;background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-md);box-shadow:var(--shadow-sm);overflow-wrap:anywhere}
.login-panel h2{margin:10px 0 8px;color:var(--text);font-size:var(--fs-display-lg)}
.login-subtitle{margin:0 0 26px;color:var(--text-muted);font-size:var(--fs-small);line-height:1.7}
.login-form{display:grid;gap:16px}
.login-field-collapse{display:grid;grid-template-rows:0fr;opacity:0;min-width:0;margin:0 -4px -16px;visibility:hidden;pointer-events:none}
.login-field-collapse.is-expanded{grid-template-rows:1fr;opacity:1;margin:0 -4px -4px;visibility:visible;pointer-events:auto}
@media(prefers-reduced-motion:no-preference){
  .login-field-collapse{transition:grid-template-rows 220ms var(--ease-out-expo),opacity 150ms var(--ease-out-expo),margin-bottom 220ms var(--ease-out-expo),visibility 0ms linear 220ms}
  .login-field-collapse.is-expanded{transition:grid-template-rows 240ms var(--ease-out-expo),opacity 180ms var(--ease-out-expo),margin-bottom 240ms var(--ease-out-expo),visibility 0ms linear 0ms}
}
.login-field-collapse-inner{min-height:0;min-width:0;overflow:hidden}
.login-field-collapse-inner>.login-field{padding:0 4px 4px}
.login-field{display:grid;gap:7px;min-width:0;color:var(--text-muted);font-size:var(--fs-small)}
.login-field>div{display:flex;align-items:center;flex-wrap:nowrap;gap:9px;min-height:44px;padding:0 12px;color:var(--accent-strong);background:var(--surface);border:1px solid var(--border-default);border-radius:var(--radius-sm);transition:border-color 150ms cubic-bezier(0.2,0,0,1),box-shadow 150ms cubic-bezier(0.2,0,0,1)}
.login-field>div:hover{border-color:var(--border-strong)}
.login-field>div:focus-within{border-color:var(--accent);box-shadow:var(--focus-ring-soft);outline:2px solid transparent;outline-offset:0}
.login-field>div>svg{flex:none;pointer-events:none}
.login-field input{flex:1 1 auto;width:auto;min-width:0;min-height:42px;padding:0;border:0;border-radius:0;outline:0;background:transparent;box-shadow:none;color:var(--text);font-size:var(--fs-body)}
.login-field input:hover,.login-field input:focus,.login-field input:focus-visible,.login-field input:-moz-ui-invalid{border:0;outline:0;box-shadow:none;background:transparent}
.login-field input:autofill,.login-field input:-webkit-autofill,.login-field input:-webkit-autofill:hover,.login-field input:-webkit-autofill:focus{-webkit-text-fill-color:var(--text);-webkit-box-shadow:0 0 0 1000px var(--surface) inset;box-shadow:0 0 0 1000px var(--surface) inset;caret-color:var(--text)}
.login-submit{width:100%;justify-content:space-between;min-height:46px;margin-top:4px;color:var(--on-accent);background:var(--accent)}
.login-submit:hover:not(:disabled){background:var(--accent-strong)}
.login-error{margin:0}
.login-switch{margin:22px 0 0;color:var(--text-muted);font-size:var(--fs-caption);text-align:center}
.login-switch button{padding:2px 6px;border:0;border-radius:var(--radius-xs);background:transparent;color:var(--accent-strong);font-weight:700;cursor:pointer;transition:color var(--motion)}
.login-switch button:hover{text-decoration:underline}
.login-panel-foot{display:grid;justify-items:center;gap:12px;margin-top:22px;padding-top:16px;border-top:1px solid var(--border-soft)}
.login-footnote{display:block;color:var(--text-subtle);font-size:var(--fs-caption);text-align:center}
.login-theme-toggle{display:inline-flex;align-items:center;gap:6px;min-height:32px;padding:4px 12px;color:var(--text-muted);background:var(--surface-soft);border:1px solid var(--border-default);border-radius:var(--radius-pill);font-size:var(--fs-caption);font-weight:500;cursor:pointer;transition:color var(--motion),border-color var(--motion),background-color var(--motion)}
.login-theme-toggle:hover{color:var(--accent-strong);border-color:var(--border-focus);background:var(--accent-soft)}
@media(max-width:900px){.login-page{grid-template-columns:1fr;max-width:640px;margin:0 auto;padding:32px 20px}.login-intro{gap:28px}.login-intro-copy h1{font-size:36px}.login-boundary{display:none}}
@media(max-width:620px){.login-panel{padding:var(--card-padding)}}
@media(max-width:620px){.login-page{padding:16px}.login-intro-copy h1{font-size:32px}.login-route{gap:8px}.login-route i{width:16px}.login-route span{font-size:var(--fs-caption)}.login-panel{padding:var(--card-padding)}}
</style>

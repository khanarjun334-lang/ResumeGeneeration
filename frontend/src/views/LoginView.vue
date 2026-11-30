<script setup lang="ts">
  import { ref, onMounted } from 'vue'
  import { useRouter } from 'vue-router'
  import { useAuthStore } from '@/stores/auth'
  import { useI18n } from 'vue-i18n'
  import client from '@/api/client'
  import AtButton from '@/components/atelier/AtButton.vue'
  import AtInput from '@/components/atelier/AtInput.vue'
  import LangSwitch from '@/components/atelier/LangSwitch.vue'

  const { t } = useI18n()
  const router = useRouter()
  const auth = useAuthStore()

  const account = ref('')
  const password = ref('')
  const code = ref('')
  const err = ref('')
  const busy = ref(false)
  const codeSent = ref(false)
  const activeMethod = ref('password')
  const loginMethods = ref<Array<{ method: string; configured: boolean }>>([])
  const oauthProviders = ref<Array<{ provider: string; configured: boolean }>>([])

  onMounted(async () => {
    try {
      const { data } = await client.get('/auth/methods')
      loginMethods.value = (data.data?.loginMethods || []).filter((m: any) => m.configured)
      oauthProviders.value = (data.data?.oauthProviders || []).filter((p: any) => p.configured)
      if (
        loginMethods.value.length &&
        !loginMethods.value.some((m) => m.method === activeMethod.value)
      ) {
        activeMethod.value = loginMethods.value[0].method
      }
    } catch {
      // 后端暂不可用时回退到密码登录
    }
  })

  const methodLabel = (method: string) =>
    method === 'email_code'
      ? t('login.emailCode')
      : method === 'sms_code'
        ? t('login.smsCode')
        : t('login.login')

  async function sendCode() {
    err.value = ''
    if (!account.value.trim()) {
      err.value = '请先输入邮箱或手机号'
      return
    }
    busy.value = true
    try {
      const path = activeMethod.value === 'sms_code' ? '/auth/sms-code/send' : '/auth/email-code/send'
      const payload: Record<string, string> =
        activeMethod.value === 'sms_code' ? { phone: account.value } : { email: account.value }
      await client.post(path, payload)
      codeSent.value = true
    } catch (e: any) {
      err.value = e.response?.data?.message || '验证码发送失败，请稍后重试'
    } finally {
      busy.value = false
    }
  }

  async function submit() {
    err.value = ''
    busy.value = true
    try {
      if (activeMethod.value === 'password') {
        await auth.login(account.value, password.value)
      } else {
        const payload: Record<string, string> =
          activeMethod.value === 'sms_code'
            ? { phone: account.value, code: code.value }
            : { email: account.value, code: code.value }
        await auth.loginByMethod(activeMethod.value, payload)
      }
      router.push('/workbench')
    } catch (e: any) {
      err.value = e.response?.data?.message || e.response?.data?.msg || '登录失败，请稍后重试'
    } finally {
      busy.value = false
    }
  }

  function oauthLogin(provider: string) {
    window.location.href = `/api/auth/oauth/${provider}/authorize`
  }
</script>
<template>
  <div class="min-h-screen bg-[#fbf9f5] flex">
    <!-- Left — Editorial -->
    <div class="hidden lg:flex w-[48%] bg-[#0f0f0e] text-white p-12 flex-col justify-between">
      <div class="font-[Newsreader] text-[20px]">简历工坊</div>
      <div>
        <p class="font-[Newsreader] text-[40px] leading-[1.1] tracking-[-0.03em]">
          {{ t('login.slogan') }}
        </p>
        <p class="font-[JetBrains_Mono] text-[11px] tracking-[0.06em] uppercase text-white/60 mt-6">
          RESUME ATELIER — 专业简历编辑
        </p>
        <div class="mt-8 flex gap-2">
          <span class="w-8 h-[1px] bg-white/20 mt-2"></span>
          <p class="text-sm text-white/70 max-w-sm">{{ t('login.sloganDesc') }}</p>
        </div>
      </div>
      <p class="font-[JetBrains_Mono] text-[11px] text-white/40">
        © 2026 Resume Atelier · AI PRECISION
      </p>
    </div>
    <!-- Right — Form -->
    <div class="flex-1 flex items-center justify-center p-6 bg-[#fbf9f5] relative">
      <div class="absolute top-6 right-6"><LangSwitch /></div>
      <div
        class="w-full max-w-sm bg-white border border-[#eae8e3] rounded-xl p-6 shadow-[0_4px_24px_rgba(0,0,0,0.04)]"
      >
        <h1 class="font-[Newsreader] text-[24px] text-center text-black">{{ t('login.title') }}</h1>
        <p
          class="font-[JetBrains_Mono] text-[11px] text-center text-[#777871] mt-1 tracking-widest uppercase"
        >
          {{ t('login.welcome') }}
        </p>

        <div v-if="loginMethods.length > 1" class="mt-5 flex border-b border-[#eae8e3]">
          <button
            v-for="m in loginMethods"
            :key="m.method"
            @click="activeMethod = m.method; err = ''"
            :class="[
              'flex-1 pb-2 text-[12px] transition-colors',
              activeMethod === m.method
                ? 'text-black border-b-2 border-black font-medium'
                : 'text-[#888] hover:text-black',
            ]"
          >
            {{ methodLabel(m.method) }}
          </button>
        </div>

        <div class="mt-6 space-y-3">
          <AtInput
            v-model="account"
            :label="t('login.account')"
            :placeholder="activeMethod === 'sms_code' ? '13800000000' : 'name@example.com'"
          />

          <template v-if="activeMethod === 'password'">
            <AtInput v-model="password" :label="t('login.password')" type="password" />
          </template>
          <template v-else>
            <div class="flex items-end gap-2">
              <div class="flex-1">
                <AtInput v-model="code" :label="t('login.code')" placeholder="6 位验证码" />
              </div>
              <button
                @click="sendCode"
                :disabled="busy"
                class="h-[38px] px-3 shrink-0 rounded-[10px] border border-line text-[12px] text-ink hover:border-ink transition disabled:opacity-40"
              >
                {{ codeSent ? '重新发送' : t('login.sendCode') }}
              </button>
            </div>
          </template>

          <p
            v-if="err"
            role="alert"
            class="text-sm text-[#ba1a1a] bg-[#ffdad6] border border-[#ffb4a6] rounded-lg px-3 py-2"
          >
            {{ err }}
          </p>

          <AtButton class="w-full" :disabled="busy" @click="submit">
            {{ busy ? '请稍候…' : t('login.login') }}
          </AtButton>

          <template v-if="oauthProviders.length">
            <div class="flex items-center gap-3 py-1">
              <span class="flex-1 h-px bg-[#eae8e3]"></span>
              <span class="text-[11px] text-[#999]">{{ t('login.thirdParty') }}</span>
              <span class="flex-1 h-px bg-[#eae8e3]"></span>
            </div>
            <div class="flex gap-2">
              <button
                v-for="p in oauthProviders"
                :key="p.provider"
                @click="oauthLogin(p.provider)"
                class="flex-1 h-9 rounded-full border border-line text-[12px] capitalize hover:border-ink transition"
              >
                {{ p.provider }}
              </button>
            </div>
          </template>
        </div>
      </div>
    </div>
  </div>
</template>

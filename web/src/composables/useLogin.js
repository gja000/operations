import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { login } from '@/api/auth'
import { saveSession } from '@/api/session'

const HOME = { om: '/om/workbench', es: '/es/home', ce: '/ce/home' }

/**
 * 登录逻辑复用。
 *
 * 三端登录页各自独立渲染，但共用同一后端接口与校验流程；
 * 差异只在 portal 与页面视觉，不复制业务逻辑。
 */
export function useLogin(portal) {
  const router = useRouter()
  const form = reactive({ username: '', password: '' })
  const loading = ref(false)
  const error = ref('')

  async function submit() {
    if (!form.username || !form.password) {
      error.value = '请输入用户名与口令'
      return
    }
    loading.value = true
    error.value = ''
    try {
      const data = await login({ username: form.username, password: form.password, portal })
      // data: { token, expiresAt, portal, user }
      saveSession(portal, data.token, data.user)
      router.replace(HOME[portal])
    } catch (e) {
      error.value =
        e?.response?.data?.message || e?.message || '登录失败，请检查账号与口令'
    } finally {
      loading.value = false
    }
  }

  return { form, loading, error, submit }
}

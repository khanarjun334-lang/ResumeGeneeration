<script setup lang="ts">
  import { ref, onMounted, onUnmounted, watch, computed, nextTick } from 'vue'
  import { useRoute } from 'vue-router'
  import { useI18n } from 'vue-i18n'
  import client from '@/api/client'
  import { useResumeStore } from '@/stores/resume'
  import type { SectionDTO, RenderSettings, ShareResponse } from '@/api/types'
  import AtModal from '@/components/atelier/AtModal.vue'
  import SectionEditor from '@/components/editor/SectionEditor.vue'
  import { pushToast, toastState } from '@/composables/useToast'
  import DOMPurify from 'dompurify'

  const { t } = useI18n()

  const route = useRoute()
  const id = route.params.id as string
  const store = useResumeStore()

  const html = ref('')
  // 后端返回完整 HTML（含 <style> 排版 CSS）。DOMPurify 默认会清理 style 内容，
  // 因此手工拆分 <style> 与 <body>：style 原样保留（后端生成、可信），body 净化后拼装，
  // 再由 iframe sandbox 隔离渲染。
  const safeHtml = computed(() => {
    const raw = html.value || ''
    const styleMatch = raw.match(/<style[^>]*>([\s\S]*?)<\/style>/i)
    const bodyMatch = raw.match(/<body[^>]*>([\s\S]*?)<\/body>/i)
    const css = styleMatch ? styleMatch[1] : ''
    const bodyRaw = bodyMatch ? bodyMatch[1] : raw
    let body = DOMPurify.sanitize(bodyRaw, {
      FORBID_TAGS: ['script', 'iframe', 'object', 'embed', 'form', 'style'],
      FORBID_ATTR: ['onerror', 'onclick', 'onload', 'onmouseover'],
    })
    // 技能分类英文枚举 → 中文显示
    const skillLabels: Record<string, string> = {
      programming_language: '编程语言', frontend: '前端', backend: '后端', database: '数据库',
      ai_data: 'AI / 数据', design: '设计', office: '办公软件', language: '语言',
      professional_tool: '专业工具', other: '其他',
    }
    Object.entries(skillLabels).forEach(([en, zh]) => {
      body = body.replace(new RegExp(`>${en}<`, 'g'), `>${zh}<`)
    })
    return `<!doctype html><html><head><meta charset="utf-8"><style>${css}</style></head><body>${body}</body></html>`
  })
  const saving = ref(false)
  let timer: any = null
  let rsTimer: any = null

  const zoom = ref(100)
  const viewMode = ref<'preview' | 'split' | 'focus'>('split')
  const activeId = ref<string | null>(null)
  const mobileSheetOpen = ref(false)
  const addMenuOpen = ref(false)
  const richRef = ref<HTMLDivElement | null>(null)

  const addMenu = [
    { type: 'profile' as const, label: '基本信息' },
    { type: 'skill' as const, label: '专业技能' },
    { type: 'work' as const, label: '工作经验' },
    { type: 'project' as const, label: '项目经历' },
    { type: 'education' as const, label: '教育经历' },
    { type: 'introduction' as const, label: '自我评价' },
    { type: 'custom' as const, label: '自定义模块' },
  ]

  const defaultFontFamily = '"Noto Sans SC", "Microsoft YaHei", sans-serif'

  const themeColors = [
    '#ff6a00', '#1f2328', '#7b61ff', '#2fa36b', '#d93025',
    '#1a73e8', '#6b7280', '#b7b7b2',
  ]

  const isPreview = computed(() => viewMode.value === 'preview')
  const isFocus = computed(() => viewMode.value === 'focus')

  // ---- Share state ----
  const shareOpen = ref(false)
  const shareData = ref<ShareResponse | null>(null)
  const shareHideContact = ref(false)
  const shareExpiresAt = ref('') // YYYY-MM-DD
  const shareLoading = ref(false)
  const shareUrl = computed(() => {
    if (!shareData.value) return ''
    const token = shareData.value.token
    const url = (shareData.value as any).url
    if (url && typeof url === 'string' && url.startsWith('http')) return url
    return `${window.location.origin}/share/${token}`
  })

  async function fetchShare() {
    try {
      const { data } = await client.get(`/resumes/${id}/share`)
      const resp = data?.data as ShareResponse | null
      if (resp && resp.token) {
        shareData.value = resp
        shareHideContact.value = !!resp.hideContact
        shareExpiresAt.value = resp.expiresAt ? String(resp.expiresAt).split('T')[0] : ''
      } else {
        shareData.value = null
      }
    } catch {
      shareData.value = null
    }
  }

  async function createShare() {
    shareLoading.value = true
    const hadShare = !!shareData.value
    try {
      const payload: Record<string, unknown> = { hideContact: shareHideContact.value }
      if (shareExpiresAt.value) payload.expiresAt = `${shareExpiresAt.value}T00:00:00`
      const { data } = await client.post(`/resumes/${id}/share`, payload)
      if (data.code !== 200) throw new Error(data.message || '创建失败')
      const resp = data.data as ShareResponse
      shareData.value = resp
      shareHideContact.value = !!resp.hideContact
      shareExpiresAt.value = resp.expiresAt
        ? String(resp.expiresAt).split('T')[0]
        : shareExpiresAt.value
          ? shareExpiresAt.value
          : ''
      if (!resp.expiresAt) shareExpiresAt.value = shareExpiresAt.value ? shareExpiresAt.value : ''
      pushToast(hadShare ? '分享已更新' : '分享已创建')
    } catch (e: any) {
      const msg = e?.response?.data?.message || e?.message || '创建失败'
      pushToast(msg)
    } finally {
      shareLoading.value = false
    }
  }

  async function closeShare() {
    shareLoading.value = true
    try {
      const { data } = await client.delete(`/resumes/${id}/share`)
      if (data.code !== undefined && data.code !== 200) throw new Error(data.message || '关闭失败')
      shareData.value = null
      pushToast('分享已关闭')
    } catch (e: any) {
      const msg = e?.response?.data?.message || e?.message || '关闭失败'
      pushToast(msg)
    } finally {
      shareLoading.value = false
    }
  }

  async function copyShareLink() {
    if (!shareUrl.value) return
    try {
      await navigator.clipboard.writeText(shareUrl.value)
      pushToast('已复制链接')
    } catch {
      // fallback
      const ta = document.createElement('textarea')
      ta.value = shareUrl.value
      document.body.appendChild(ta)
      ta.select()
      document.execCommand('copy')
      document.body.removeChild(ta)
      pushToast('已复制链接')
    }
  }

  const templates = ref<{ id: string; name: string }[]>([])
  async function fetchTemplates() {
    try {
      const { data } = await client.get('/templates')
      const raw: any = (data as any)?.data ?? data ?? []
      if (Array.isArray(raw)) templates.value = raw.map((t: any) => ({ id: t.id, name: t.name }))
    } catch {}
  }
  async function switchTemplate(tplId: string) {
    if (!store.current || tplId === store.current.templateId) return
    try {
      const res = await store.update(id, { templateId: tplId, version: store.current.version } as any)
      if (store.current) store.current.templateId = tplId
      if (store.current) store.current.version = (res as any).version ?? store.current.version + 1
      preview()
      pushToast('模板已切换')
    } catch (e: any) {
      if (e?.response?.data?.code === 2012) { await store.fetchOne(id); preview(); pushToast('版本冲突，已刷新') }
      else pushToast(e?.response?.data?.message || '切换失败')
    }
  }

  onMounted(async () => {
    await store.fetchOne(id)
    if (store.current?.sections?.length) activeId.value = store.current.sections[0].id
    await nextTick()
    syncRichFromSection()
    preview()
    fetchShare()
    fetchTemplates()
  })

  async function preview() {
    try {
      const { data } = await client.get(`/resumes/${id}/preview`, { params: {}, responseType: 'text' as any })
      const htmlStr = typeof data === 'string' ? data : (data?.data ?? '')
      html.value = typeof htmlStr === 'string' ? htmlStr : ''
    } catch {
      html.value = ''
    }
  }

  // autosave with single debounced queue to avoid 429/409
  let pendingSave = false
  let pendingPayload: any = null
  function scheduleSave(payload: any, delay = 1800) {
    pendingPayload = { ... (pendingPayload || {}), ...payload }
    clearTimeout(timer)
    clearTimeout(rsTimer)
    timer = setTimeout(async () => {
      if (!store.current || !pendingPayload) return
      if (saving.value) { pendingSave = true; return }
      const toSend = pendingPayload
      pendingPayload = null
      saving.value = true
      try {
        if (toSend.sections) {
          const sanitized = toSend.sections.map((s: any) => {
            const listTypes = ['education', 'work', 'project', 'skill']
            if (listTypes.includes(s.type) && !Array.isArray(s.data)) s.data = []
            if (!listTypes.includes(s.type) && Array.isArray(s.data)) s.data = {}
            return s
          })
          toSend.sections = sanitized
        }
        const res = await store.update(id, { ...toSend, version: store.current.version })
        if (store.current) store.current.version = res.version ?? store.current.version + 1
        preview()
      } catch (e: any) {
        if (e.response?.data?.code === 2012) {
          try { await store.fetchOne(id); preview() } catch {}
          pushToast('版本冲突，已刷新最新')
        } else if (e.response?.status === 429) {
          pushToast('保存过于频繁，请稍后')
          pendingPayload = { ...pendingPayload, ...toSend }
          pendingSave = true
        } else if (e.response?.data?.code === 400) {
          pushToast(e.response?.data?.message || '保存失败')
        }
      } finally {
        saving.value = false
        if (pendingSave) { pendingSave = false; if (pendingPayload) scheduleSave(pendingPayload, 500) }
      }
    }, delay)
  }
  watch(() => store.current?.sections, (v) => { if (!v) return; scheduleSave({ sections: v }, 1800) }, { deep: true })
  watch(() => store.current?.renderSettings, (v) => { if (!v) return; scheduleSave({ renderSettings: v }, 1800) }, { deep: true })

  let pdfTimer: ReturnType<typeof setTimeout> | null = null
  let pdfCancelled = false
  async function pollPdf(taskId: string, attempts = 0) {
    const maxAttempts = 60
    if (pdfCancelled) return
    if (attempts > maxAttempts) {
      pushToast('导出超时，请稍后重试')
      return
    }
    try {
      const t = (await client.get(`/pdf/tasks/${taskId}`)).data.data
      if (pdfCancelled) return
      if (t.status === 'success') {
        const base = ((import.meta as any).env?.VITE_API_BASE || '/api').replace(/\/+$/, '')
        window.open(`${base}/pdf/download/${taskId}`)
        return
      } else if (t.status === 'failed') {
        pushToast('导出失败: ' + (t.errorMsg || 'unknown'))
        return
      }
    } catch {
      if (pdfCancelled) return
    }
    if (pdfCancelled) return
    pdfTimer = setTimeout(() => pollPdf(taskId, attempts + 1), 1000)
  }
  async function exportPdf() {
    const { data } = await client.post('/pdf/export', { resumeId: id })
    const taskId = data.data.taskId
    if (pdfTimer) clearTimeout(pdfTimer)
    pdfCancelled = false
    pushToast('已提交导出任务，处理中…')
    pollPdf(taskId, 0)
  }
  onUnmounted(() => {
    pdfCancelled = true
    if (pdfTimer) clearTimeout(pdfTimer)
  })

  function setZoom(d: number) {
    zoom.value = Math.min(150, Math.max(50, zoom.value + d))
  }

  const activeSection = computed(
    () => store.current?.sections.find((s) => s.id === activeId.value) || null
  )

  function syncRichFromSection() {
    const sec = activeSection.value
    if (!richRef.value || !sec) return
    richRef.value.innerHTML =
      sec.data?.content || sec.data?.description || sec.data?.summary || ''
  }

  function syncRichToSection() {
    const sec = activeSection.value
    if (!richRef.value || !sec) return
    if (!sec.data) sec.data = {}
    sec.data.content = richRef.value.innerHTML
    if (store.current) store.current.sections = [...store.current.sections]
  }

  function onRichInput() {
    syncRichToSection()
  }

  function execCmd(cmd: string, value?: string) {
    richRef.value?.focus()
    document.execCommand(cmd, false, value)
    syncRichToSection()
  }

  watch(activeId, async () => {
    await nextTick()
    syncRichFromSection()
  })

  function toggleVisible(s: SectionDTO) {
    s.visible = !s.visible
    // trigger watch via assignment
    if (store.current) store.current.sections = [...store.current.sections]
  }

  function removeSection(s: SectionDTO) {
    if (!store.current) return
    store.current.sections = store.current.sections.filter((x) => x.id !== s.id)
    if (activeId.value === s.id) activeId.value = store.current.sections[0]?.id || null
  }

  function addSection(type: SectionDTO['type'] = 'education') {
    if (!store.current) return
    const idNew = 'sec_' + Date.now()
    const titles: Record<string, string> = {
      profile: t('editor.profile'),
      education: t('editor.education'),
      work: t('editor.work'),
      project: t('editor.project'),
      skill: t('editor.skill'),
      introduction: t('editor.introduction'),
      custom: 'Custom',
    }
    store.current.sections.push({
      id: idNew,
      type,
      title: titles[type] || 'Custom',
      order: store.current.sections.length,
      visible: true,
      data: (['education','work','project','skill'].includes(type) ? [] : {}),
    })
    activeId.value = idNew
  }

  function updateField(sectionId: string, key: string, val: any) {
    const sec = store.current?.sections.find((s) => s.id === sectionId)
    if (!sec) return
    if (!sec.data) sec.data = {}
    sec.data[key] = val
    // trigger deep watch — reassign array to ensure reactivity
    if (store.current) store.current.sections = [...store.current.sections]
  }

  function updateRender<K extends keyof RenderSettings>(key: K, val: RenderSettings[K]) {
    if (!store.current) return
    if (!store.current.renderSettings) store.current.renderSettings = {}
    ;(store.current.renderSettings as any)[key] = val
  }

  function handleJsonInput(e: Event) {
    try {
      const v = (e.target as HTMLTextAreaElement).value
      if (!activeSection.value) return
      activeSection.value.data = JSON.parse(v)
      if (store.current) store.current.sections = [...store.current.sections]
    } catch {}
  }

  const sectionIcon: Record<string, string> = {
    profile: 'person',
    education: 'school',
    work: 'work',
    project: 'folder',
    skill: 'psychology',
    introduction: 'article',
    custom: 'extension',
  }

  // ---- 字段列表式编辑 ----
  const sectionLabel: Record<string, string> = {
    profile: '基本信息', skill: '专业技能', work: '工作经验',
    project: '项目经历', education: '教育经历', introduction: '自我评价', custom: '自定义模块',
  }
  function displayTitle(s: SectionDTO): string {
    return sectionLabel[s.type] || s.title || '自定义模块'
  }
  // 基本信息字段定义：key 与后端渲染契约一致
  const profileFields: { key: string; label: string; placeholder: string }[] = [
    { key: 'name', label: '姓名', placeholder: '请输入姓名' },
    { key: 'targetPosition', label: '职位', placeholder: '如 JavaWeb 全栈工程师' },
    { key: 'availability', label: '状态', placeholder: '如 离职-随时到岗' },
    { key: 'birthDate', label: '生日', placeholder: '如 2003年7月' },
    { key: 'email', label: '邮箱', placeholder: 'name@example.com' },
    { key: 'phone', label: '电话', placeholder: '请输入手机号' },
    { key: 'city', label: '地址', placeholder: '如 南宁市青秀区' },
    { key: 'github', label: 'GitHub', placeholder: 'github.com/username' },
    { key: 'personalWebsite', label: '个人网站', placeholder: 'https://' },
  ]
  const profileSection = computed(
    () => store.current?.sections.find((s) => s.type === 'profile') || null
  )
  function hiddenSet(s: SectionDTO | null): string[] {
    if (!s) return []
    const raw = s.data?.hiddenFields
    return Array.isArray(raw) ? raw : []
  }
  function isFieldHidden(s: SectionDTO | null, key: string): boolean {
    return hiddenSet(s).includes(key)
  }
  function toggleProfileField(s: SectionDTO, key: string) {
    if (!s.data) s.data = {}
    const set = hiddenSet(s)
    const i = set.indexOf(key)
    if (i >= 0) set.splice(i, 1)
    else set.push(key)
    s.data.hiddenFields = set
    if (store.current) store.current.sections = [...store.current.sections]
  }
  function clearProfileField(s: SectionDTO, key: string) {
    if (!s.data) return
    delete s.data[key]
    if (store.current) store.current.sections = [...store.current.sections]
    pushToast('字段已清空')
  }
  const avatarInput = ref<HTMLInputElement | null>(null)
  const avatarUploading = ref(false)
  async function onAvatarPicked(e: Event) {
    const input = e.target as HTMLInputElement
    const file = input.files?.[0]
    if (!file) return
    avatarUploading.value = true
    try {
      const fd = new FormData()
      fd.append('file', file)
      fd.append('resumeId', id)
      const { data } = await client.post('/avatars/upload', fd, {
        headers: { 'Content-Type': 'multipart/form-data' },
      })
      const url = data?.data?.url || data?.data?.avatarUrl
      const sec = profileSection.value
      if (url && sec) {
        if (!sec.data) sec.data = {}
        sec.data.avatarUrl = url
        sec.data.showAvatar = true
        if (store.current) store.current.sections = [...store.current.sections]
        pushToast('头像已上传')
        preview()
      }
    } catch (e: any) {
      pushToast(e?.response?.data?.message || '头像上传失败')
    } finally {
      avatarUploading.value = false
      input.value = ''
    }
  }

  // 布局样式（映射模板）
  const layouts = [
    { key: 'classic', label: '经典单栏' },
    { key: 'double', label: '双栏' },
    { key: 'compact', label: '紧凑' },
  ]
  const activeLayout = computed(() => {
    const tid = store.current?.templateId || ''
    if (tid.includes('double')) return 'double'
    if (tid.includes('fresh') || tid.includes('compact')) return 'compact'
    return 'classic'
  })
  function pickLayout(key: string) {
    const tpl = templates.value.find((t) =>
      key === 'double' ? t.id.includes('double') || t.name.includes('双')
        : key === 'compact' ? t.id.includes('fresh') || t.name.includes('紧凑')
          : t.id.includes('classic') || t.name.includes('经典')
    )
    if (tpl) switchTemplate(tpl.id)
    else pushToast('该布局暂未配置模板')
  }

  // 简历标题编辑
  const editingTitle = ref(false)
  const titleDraft = ref('')
  async function commitTitle() {
    editingTitle.value = false
    const next = titleDraft.value.trim()
    if (!next || next === store.current?.title) return
    try {
      await client.put(`/resumes/${id}/title`, { title: next })
      if (store.current) store.current.title = next
      pushToast('标题已更新')
    } catch (e: any) {
      pushToast(e?.response?.data?.message || '标题更新失败')
    }
  }

  // 撤销 / 重做（基于 sections 快照）
  const undoStack = ref<any[][]>([])
  const redoStack = ref<any[][]>([])
  function snapshot(): any[] {
    return JSON.parse(JSON.stringify(store.current?.sections || []))
  }
  function pushHistory() {
    undoStack.value.push(snapshot())
    if (undoStack.value.length > 30) undoStack.value.shift()
    redoStack.value = []
  }
  function undo() {
    const prev = undoStack.value.pop()
    if (!prev || !store.current) return
    redoStack.value.push(snapshot())
    store.current.sections = prev as any
    preview()
  }
  function redo() {
    const next = redoStack.value.pop()
    if (!next || !store.current) return
    undoStack.value.push(snapshot())
    store.current.sections = next as any
    preview()
  }
  watch(() => store.current?.sections, () => { pushHistory() }, { deep: false })

  // 列表型模块（work/education/project/skill）条目编辑
  const listSectionTypes = ['work', 'education', 'project', 'skill']
  function isListSection(s: SectionDTO | null): boolean {
    return !!s && listSectionTypes.includes(s.type)
  }
  function itemList(s: SectionDTO | null): Record<string, any>[] {
    if (!s || !Array.isArray(s.data)) return []
    return s.data as Record<string, any>[]
  }
  function addItem(s: SectionDTO) {
    if (!Array.isArray(s.data)) s.data = []
    ;(s.data as any[]).push(newItemDefaults(s.type))
    if (store.current) store.current.sections = [...store.current.sections]
  }
  function removeItem(s: SectionDTO, idx: number) {
    if (!Array.isArray(s.data)) return
    ;(s.data as any[]).splice(idx, 1)
    if (store.current) store.current.sections = [...store.current.sections]
  }
  function updateItem(s: SectionDTO, idx: number, key: string, val: any) {
    if (!Array.isArray(s.data)) return
    ;(s.data as any[])[idx][key] = val
    if (store.current) store.current.sections = [...store.current.sections]
  }
  // 与后端 ResumeRenderService / ResumeSectionValidator 契约一致
  const itemFieldLabels: Record<string, { key: string; label: string; placeholder: string }[]> = {
    work: [
      { key: 'company', label: '公司', placeholder: '公司名称' },
      { key: 'position', label: '职位', placeholder: '担任职位' },
      { key: 'startDate', label: '开始', placeholder: '2023-06' },
      { key: 'endDate', label: '结束', placeholder: '2024-10' },
    ],
    education: [
      { key: 'school', label: '学校', placeholder: '学校名称' },
      { key: 'degree', label: '学历', placeholder: '本科 / 硕士' },
      { key: 'major', label: '专业', placeholder: '专业名称' },
      { key: 'startDate', label: '开始', placeholder: '2019-09' },
      { key: 'endDate', label: '结束', placeholder: '2023-06' },
      { key: 'description', label: '描述', placeholder: '在校经历' },
    ],
    project: [
      { key: 'name', label: '项目名', placeholder: '项目名称' },
      { key: 'role', label: '角色', placeholder: '担任角色' },
      { key: 'startDate', label: '开始', placeholder: '2023-06' },
      { key: 'endDate', label: '结束', placeholder: '2024-10' },
    ],
    skill: [
      { key: 'category', label: '分类', placeholder: '如 后端 / 数据库' },
    ],
  }
  const skillCategoryOptions = [
    { value: 'programming_language', label: '编程语言' },
    { value: 'frontend', label: '前端' },
    { value: 'backend', label: '后端' },
    { value: 'database', label: '数据库' },
    { value: 'ai_data', label: 'AI / 数据' },
    { value: 'design', label: '设计' },
    { value: 'office', label: '办公软件' },
    { value: 'language', label: '语言' },
    { value: 'professional_tool', label: '专业工具' },
    { value: 'other', label: '其他' },
  ]
  // description 在 work/project 中是字符串数组（每条 ≤200 字）
  function descList(item: Record<string, any>): string[] {
    const raw = item?.description
    if (Array.isArray(raw)) return raw
    if (typeof raw === 'string') return raw ? [raw] : []
    return []
  }
  function setDescLine(s: SectionDTO, idx: number, lineIdx: number, val: string) {
    const item = (s.data as any[])[idx]
    const list = descList(item)
    list[lineIdx] = val
    item.description = list
    if (store.current) store.current.sections = [...store.current.sections]
  }
  function addDescLine(s: SectionDTO, idx: number) {
    const item = (s.data as any[])[idx]
    const list = descList(item)
    list.push('')
    item.description = list
    if (store.current) store.current.sections = [...store.current.sections]
  }
  function removeDescLine(s: SectionDTO, idx: number, lineIdx: number) {
    const item = (s.data as any[])[idx]
    const list = descList(item)
    list.splice(lineIdx, 1)
    item.description = list
    if (store.current) store.current.sections = [...store.current.sections]
  }
  // 技能项 name 列表
  function skillNames(item: Record<string, any>): string[] {
    if (!Array.isArray(item?.items)) return []
    return item.items.map((x: any) => x?.name || '')
  }
  function setSkillName(s: SectionDTO, idx: number, skillIdx: number, val: string) {
    const item = (s.data as any[])[idx]
    if (!Array.isArray(item.items)) item.items = []
    while (item.items.length <= skillIdx) item.items.push({ name: '' })
    item.items[skillIdx].name = val
    if (store.current) store.current.sections = [...store.current.sections]
  }
  function addSkillName(s: SectionDTO, idx: number) {
    const item = (s.data as any[])[idx]
    if (!Array.isArray(item.items)) item.items = []
    item.items.push({ name: '' })
    if (store.current) store.current.sections = [...store.current.sections]
  }
  function removeSkillName(s: SectionDTO, idx: number, skillIdx: number) {
    const item = (s.data as any[])[idx]
    if (!Array.isArray(item.items)) return
    item.items.splice(skillIdx, 1)
    if (store.current) store.current.sections = [...store.current.sections]
  }
  function newItemDefaults(type: string): Record<string, any> {
    if (type === 'skill') return { category: 'other', items: [{ name: '' }] }
    if (type === 'education') return { school: '', degree: '', major: '', startDate: '', endDate: '', description: '' }
    if (type === 'work') return { company: '', position: '', startDate: '', endDate: '', description: [''] }
    if (type === 'project') return { name: '', role: '', startDate: '', endDate: '', description: [''] }
    return {}
  }
</script>

<template>
  <div
    class="h-screen flex flex-col overflow-hidden bg-[#fbf9f5] text-[#1b1c1a] antialiased"
    style="font-family: Inter, sans-serif"
  >
    <!-- TopAppBar -->
    <header
      class="h-14 shrink-0 bg-white border-b border-[#e8e6e1] flex items-center justify-between px-4 z-40"
    >
      <div class="flex items-center gap-4 min-w-0">
        <div class="flex items-center gap-2 shrink-0">
          <span
            class="w-7 h-7 rounded bg-[#ff6a00] text-white flex items-center justify-center text-[14px] font-semibold"
            >简</span
          >
          <span class="text-[15px] font-semibold text-[#1f2328]">简历工坊</span>
        </div>
        <span class="hidden sm:block h-6 w-px bg-[#e8e6e1]"></span>
        <div class="flex items-center gap-2 min-w-0">
          <input
            v-if="editingTitle"
            v-model="titleDraft"
            @keydown.enter="commitTitle"
            @blur="commitTitle"
            autofocus
            class="text-[13px] text-[#1f2328] w-[180px] px-1.5 py-0.5 border border-[#1f2328] rounded focus:outline-none"
          />
          <button
            v-else
            @click="editingTitle = true; titleDraft = store.current?.title || ''"
            class="text-[13px] text-[#1f2328] truncate max-w-[220px] hover:text-[#ff6a00]"
            title="点击重命名"
          >
            {{ store.current?.title || '个人简历' }}
          </button>
          <span class="hidden sm:flex items-center gap-1 text-[12px] text-[#8a8a87] shrink-0">
            <span
              class="w-1.5 h-1.5 rounded-full"
              :class="saving ? 'bg-[#ff6a00] animate-pulse' : 'bg-[#2fa36b]'"
            ></span>
            {{ saving ? '保存中' : '已保存' }}
          </span>
        </div>
      </div>

      <div class="flex items-center gap-2 shrink-0">
        <div class="hidden md:flex items-center gap-0.5 mr-1">
          <button
            @click="undo"
            :disabled="undoStack.length === 0"
            class="w-7 h-7 flex items-center justify-center rounded text-[#666] hover:bg-[#f2f2f0] disabled:opacity-30 disabled:cursor-not-allowed"
            title="撤销"
          >
            <span class="material-symbols-outlined text-[17px]">undo</span>
          </button>
          <button
            @click="redo"
            :disabled="redoStack.length === 0"
            class="w-7 h-7 flex items-center justify-center rounded text-[#666] hover:bg-[#f2f2f0] disabled:opacity-30 disabled:cursor-not-allowed"
            title="重做"
          >
            <span class="material-symbols-outlined text-[17px]">redo</span>
          </button>
        </div>
        <div class="hidden lg:flex items-center gap-0.5 mr-2">
          <button
            @click="setZoom(-10)"
            class="w-7 h-7 flex items-center justify-center rounded text-[#666] hover:bg-[#f2f2f0]"
          >
            <span class="material-symbols-outlined text-[17px]">remove</span>
          </button>
          <span class="w-11 text-center text-[12px] tabular-nums text-[#444]">{{ zoom }}%</span>
          <button
            @click="setZoom(10)"
            class="w-7 h-7 flex items-center justify-center rounded text-[#666] hover:bg-[#f2f2f0]"
          >
            <span class="material-symbols-outlined text-[17px]">add</span>
          </button>
        </div>
        <button
          @click="shareOpen = true"
          class="hidden sm:flex h-9 px-3 items-center gap-1.5 rounded border border-[#e3e3e0] bg-white text-[13px] text-[#1f2328] hover:border-[#1f2328]"
        >
          <span class="material-symbols-outlined text-[16px]">share</span>分享
        </button>
        <button
          @click="exportPdf"
          class="h-9 px-4 rounded bg-[#1f2328] text-white text-[13px] flex items-center gap-1 hover:opacity-90"
        >
          导出<span class="material-symbols-outlined text-[16px]">arrow_drop_down</span>
        </button>
      </div>
    </header>

    <!-- Main 4-col layout -->
    <main class="flex-1 flex overflow-hidden min-h-0">
      <!-- Marginalia 64px — JetBrains Mono hairline numbering, hidden <1280 -->
      <aside
        class="hidden w-16 shrink-0 bg-[#fbf9f5] border-r border-[#eae8e3] flex-col items-center py-8 gap-6 overflow-hidden"
        aria-hidden="true"
      >
        <span
          class="font-[JetBrains_Mono] text-[11px] tracking-[0.06em] font-medium text-[#8a8a87] [writing-mode:vertical-lr] rotate-180"
          >MARGINALIA — 01</span
        >
        <div class="flex flex-col items-center gap-3 w-full px-2">
          <template v-for="(s, i) in store.current?.sections || []" :key="s.id">
            <button
              @click="activeId = s.id"
              :class="[
                'w-full flex flex-col items-center gap-1 py-2 rounded-md transition-colors',
                activeId === s.id
                  ? 'bg-[#efeeea] text-black'
                  : 'text-[#8a8a87] hover:text-black hover:bg-[#f5f3f0]',
              ]"
              :title="s.title"
            >
              <span
                class="font-[JetBrains_Mono] text-[11px] font-medium tabular-nums leading-none"
                >{{ String(i + 1).padStart(2, '0') }}</span
              >
              <span class="material-symbols-outlined text-[16px] leading-none opacity-60">{{
                sectionIcon[s.type] || 'article'
              }}</span>
            </button>
            <div
              v-if="i < (store.current?.sections.length || 0) - 1"
              class="w-px h-3 bg-[#eae8e3]"
            ></div>
          </template>
        </div>
        <div class="w-px flex-1 bg-[#eae8e3] min-h-[24px]"></div>
        <span class="font-[JetBrains_Mono] text-[10px] tracking-[0.08em] text-[#c7c7c0]"
          >— ED —</span
        >
      </aside>

      <!-- Left sections + theme + typography -->
      <aside
        v-show="!isPreview"
        :class="[
          'shrink-0 bg-[#fbf9f5] border-r border-[#c7c7c0] flex flex-col overflow-hidden',
          isFocus ? 'w-[280px]' : 'w-[240px]',
          'hidden md:flex',
        ]"
      >
        <!-- Section layers -->
        <div class="px-4 pt-4 pb-3 border-b border-[#eae8e3] shrink-0">
          <div class="flex items-center justify-between mb-3">
            <h3
              class="font-[JetBrains_Mono] text-[11px] tracking-[0.14em] font-medium uppercase text-[#464742]"
            >
              布局
            </h3>
            <span class="text-[11px] text-[#999] tabular-nums"
              >{{ store.current?.sections.length || 0 }} 个模块</span
            >
          </div>
          <ul class="space-y-1 max-h-[28vh] overflow-y-auto pr-1 -mr-1 custom-scroll">
            <li
              v-for="s in store.current?.sections || []"
              :key="s.id"
              @click="activeId = s.id"
              :class="[
                'group flex items-center justify-between px-2.5 py-2 rounded-md cursor-pointer border-l-2 transition-colors',
                activeId === s.id
                  ? 'bg-[#f5f3f0] border-black text-black'
                  : 'border-transparent hover:bg-[#efeeea] text-[#464742] hover:text-black',
              ]"
            >
              <div class="flex items-center gap-2 min-w-0">
                <span
                  class="material-symbols-outlined text-[16px] text-[#8a8a87] cursor-grab shrink-0"
                  >drag_indicator</span
                >
                  <span
                    class="text-[13px] font-medium truncate"
                    :class="activeId === s.id ? 'font-semibold' : ''"
                    >{{ displayTitle(s) }}</span
                  >
                <span v-if="!s.visible" class="text-[10px] text-[#8a8a87] ml-1">· 已隐藏</span>
              </div>
              <div
                :class="[
                  'flex items-center gap-0.5 shrink-0',
                  activeId === s.id ? 'opacity-100' : 'opacity-0 group-hover:opacity-100',
                ]"
              >
                <button
                  @click.stop="toggleVisible(s)"
                  class="w-7 h-7 flex items-center justify-center rounded hover:bg-white transition-colors"
                >
                  <span
                    class="material-symbols-outlined text-[16px]"
                    :class="s.visible ? 'text-[#1b1c1a]' : 'text-[#8a8a87]'"
                    >{{ s.visible ? 'visibility' : 'visibility_off' }}</span
                  >
                </button>
                <button
                  @click.stop="removeSection(s)"
                  class="w-7 h-7 flex items-center justify-center rounded hover:bg-white text-[#8a8a87] hover:text-[#ba1a1a] transition-colors"
                >
                  <span class="material-symbols-outlined text-[16px]">delete</span>
                </button>
              </div>
            </li>
          </ul>
          <div class="relative mt-3">
            <button
              @click="addMenuOpen = !addMenuOpen"
              class="w-full h-8 rounded border border-[#e3e3e0] bg-white text-[13px] text-[#444] flex items-center justify-center gap-1 hover:border-[#1f2328]"
            >
              <span class="material-symbols-outlined text-[15px]">add</span> 添加模块
            </button>
            <div
              v-if="addMenuOpen"
              class="absolute left-0 right-0 top-9 z-20 bg-white border border-[#e3e3e0] rounded shadow-sm py-1"
            >
              <button
                v-for="item in addMenu"
                :key="item.type"
                @click="addSection(item.type); addMenuOpen = false"
                class="w-full text-left px-3 py-1.5 text-[13px] text-[#333] hover:bg-[#f5f5f5]"
              >
                {{ item.label }}
              </button>
            </div>
          </div>
        </div>

        <!-- Theme + Typography -->
        <div class="px-4 py-4 border-b border-[#eae8e3] shrink-0 space-y-4">
          <div>
            <div class="flex items-center justify-between mb-2">
              <span class="text-[13px] font-medium text-[#1f2328]">主题色</span>
              <button class="text-[12px] text-[#777] hover:text-black">自定义</button>
            </div>
            <div class="flex flex-wrap items-center gap-2">
              <button
                v-for="c in themeColors"
                :key="c"
                @click="updateRender('accentColor', c)"
                :class="[
                  'w-6 h-6 rounded-full border transition-transform',
                  (store.current?.renderSettings?.accentColor || '#ff6a00') === c
                    ? 'ring-2 ring-[#1f2328] ring-offset-1 scale-110'
                    : 'border-black/10 hover:scale-110',
                ]"
                :style="{ background: c }"
              ></button>
            </div>
          </div>
          <div>
            <span class="block text-[13px] font-medium text-[#1f2328] mb-2">排版</span>
            <label class="block text-[12px] text-[#777] mb-1">字体</label>
            <select
              :value="store.current?.renderSettings?.fontFamily || defaultFontFamily"
              @change="updateRender('fontFamily', ($event.target as HTMLSelectElement).value)"
              class="w-full h-9 px-2.5 bg-white border border-[#e3e3e0] rounded text-[12px] text-[#1f2328] focus:outline-none focus:border-[#1f2328]"
            >
              <option value="&quot;Noto Sans SC&quot;, &quot;Microsoft YaHei&quot;, sans-serif">阿里巴巴普惠体</option>
              <option value="Arial, sans-serif">Arial</option>
              <option value="&quot;Source Han Sans SC&quot;, &quot;Noto Sans SC&quot;, sans-serif">思源黑体</option>
              <option value="&quot;SimSun&quot;, serif">宋体</option>
            </select>
          </div>
        </div>

        <!-- Bottom settings hint hidden in 1:1 mode -->
        <!-- Atelier AI: SectionEditor with resumeId passthrough for rich-text capsules (hairline Pill) -->
        <div class="hidden">
          <SectionEditor
            v-if="store.current?.sections"
            :sections="store.current.sections"
            :resumeId="id"
            @update:sections="(v) => store.current && (store.current.sections = v)"
          />
        </div>
      </aside>

      <!-- Center Canvas — Warm Desk #EDE9E3 + A4 210x297 shadow-paper -->
      <section class="order-3 flex-1 bg-[#F5F5F5] relative flex flex-col overflow-hidden min-w-0 border-l border-[#e8e6e1]">
        <!-- Floating polishing pill (when saving) -->
        <div
          v-if="saving"
          class="absolute top-4 right-4 lg:right-6 z-20 bg-black text-white font-[JetBrains_Mono] text-[11px] tracking-[0.06em] font-medium px-4 py-2 rounded-full flex items-center gap-2 shadow-xl"
        >
          <span class="w-1.5 h-1.5 rounded-full bg-[#FF3B1F] animate-pulse"></span> POLISHING…
        </div>

        <!-- Zoom / focus helpers -->
        <div class="absolute top-4 left-4 z-10 hidden lg:flex items-center gap-2">
          <span
            class="font-[JetBrains_Mono] text-[11px] tracking-[0.06em] font-medium text-[#8a8a87] bg-white/80 backdrop-blur px-2.5 py-1 rounded-full border border-[#eae8e3]"
            >A4 · 210×297</span
          >
          <span
            v-if="isFocus"
            class="font-[JetBrains_Mono] text-[11px] tracking-[0.06em] font-medium text-[#8a8a87] bg-[#FF3B1F]/10 text-[#93000a] px-2.5 py-1 rounded-full border border-[#ffb4a6]"
            >Focus Mode</span
          >
        </div>

        <!-- Scrollable desk -->
        <div
          class="flex-1 overflow-auto p-4 lg:p-8 xl:p-12 flex justify-center items-start custom-scroll"
          :class="isFocus ? 'bg-[#f5f3f0]' : ''"
        >
          <div
            class="shrink-0 relative flex overflow-hidden"
            :style="{
              transform: `scale(${zoom / 100})`,
              transformOrigin: 'top center',
              marginBottom: zoom !== 100 ? `calc((1 - ${zoom / 100}) * 297mm * -1)` : undefined,
            }"
          >
            <!-- Content area — backend HTML already carries A4 padding -->
            <div class="flex-1 text-[#0F0F0E] min-w-0">
              <!-- Rendered html from backend — iframe 隔离渲染，完整保留 <style> 排版 -->
              <iframe
                v-if="safeHtml"
                :srcdoc="safeHtml"
                sandbox="allow-same-origin"
                class="border-0 bg-white"
                style="width: 210mm; min-height: 297mm; display: block"
                title="简历预览"
              ></iframe>

              <!-- Fallback mock (when no html) — 示例占位 -->
              <template v-else>
                <!-- Header -->
                <div class="border-b border-black pb-6 lg:pb-8">
                  <h1
                    class="font-[Newsreader] text-[40px] font-medium tracking-tight leading-none text-black"
                  >
                    {{
                      activeSection?.type === 'profile'
                        ? store.current?.sections.find((s) => s.type === 'profile')?.data?.name ||
                          '示例姓名'
                        : '示例姓名'
                    }}
                  </h1>
                  <p
                    class="font-[JetBrains_Mono] text-[11px] tracking-[0.06em] font-medium text-[#464742] mt-3 flex flex-wrap gap-2 lg:gap-4"
                  >
                    <span>{{
                      store.current?.sections.find((s) => s.type === 'profile')?.data?.email ||
                      'sample@example.com'
                    }}</span>
                    <span class="text-[#c7c7c0]">·</span>
                    <span>{{
                      store.current?.sections.find((s) => s.type === 'profile')?.data?.location ||
                      '上海'
                    }}</span>
                    <span class="text-[#c7c7c0]">·</span>
                    <span>portfolio.design</span>
                  </p>
                </div>

                <!-- Profile dimmed -->
                <div class="opacity-60">
                  <h2
                    class="font-[Newsreader] text-[12px] font-semibold tracking-[0.16em] uppercase text-black mb-3"
                  >
                    {{ t('editor.profile') }}
                  </h2>
                  <p class="font-[Inter] text-[14px] leading-[22px] text-black">
                    {{
                      store.current?.sections.find((s) => s.type === 'profile')?.data?.summary ||
                      'A multi-disciplinary designer focusing on digital craft and systematic approaches to complex interfaces. Over 8 years of experience building tools for creatives.'
                    }}
                  </p>
                </div>

                <!-- Education active highlight with left accent -->
                <div class="relative">
                  <div
                    class="absolute -left-8 lg:-left-12 top-0 h-full w-[3px] bg-black hidden sm:block"
                  ></div>
                  <h2
                    class="font-[Newsreader] text-[12px] font-semibold tracking-[0.16em] uppercase text-black mb-4"
                  >
                    {{ t('editor.education') }}
                  </h2>
                  <div
                    v-for="s in store.current?.sections.filter((s) => s.type === 'education') || [
                      {
                        data: {
                          institution: 'University of Design',
                          degree: 'MFA',
                          major: 'Interaction Design',
                          startDate: 'Sep 2018',
                          endDate: 'May 2020',
                          description:
                            'Focused on human-computer interaction, tangible interfaces, and generative typography.',
                        },
                      } as any,
                    ]"
                    :key="s.id"
                    class="mb-6"
                  >
                    <div class="flex justify-between items-baseline gap-4 mb-1">
                      <h3 class="font-[Inter] text-[15px] font-semibold text-black">
                        {{ s.data?.institution || s.data?.school || 'University of Design' }}
                      </h3>
                      <span
                        class="font-[JetBrains_Mono] text-[11px] tracking-[0.06em] font-medium text-[#464742] shrink-0"
                        >{{
                          (s.data?.startDate || 'Sep 2018') +
                          ' — ' +
                          (s.data?.endDate || 'May 2020')
                        }}</span
                      >
                    </div>
                    <p class="font-[Inter] text-[13px] italic text-[#464742] mb-1.5">
                      {{
                        (s.data?.degree || 'MFA') + ' ' + (s.data?.major || 'Interaction Design')
                      }}
                    </p>
                    <p class="font-[Inter] text-[13px] leading-[20px] text-black">
                      {{
                        s.data?.description ||
                        'Focused on human-computer interaction, tangible interfaces, and generative typography.'
                      }}
                    </p>
                  </div>
                </div>

                <!-- Work skeleton -->
                <div class="opacity-60">
                  <h2
                    class="font-[Newsreader] text-[12px] font-semibold tracking-[0.16em] uppercase text-black mb-4"
                  >
                    {{ t('editor.work') }}
                  </h2>
                  <div
                    v-if="
                      (store.current?.sections.filter((s) => s.type === 'work').length || 0) > 0
                    "
                    class="space-y-4"
                  >
                    <div
                      v-for="w in store.current?.sections.filter((s) => s.type === 'work')"
                      :key="w.id"
                    >
                      <div class="h-4 bg-[#eae8e3]/60 rounded w-1/3 mb-2">
                        {{ w.data?.company }}
                      </div>
                      <div class="text-[13px] text-black">
                        {{ w.data?.position }} · {{ w.data?.startDate }} — {{ w.data?.endDate }}
                      </div>
                      <div class="text-[13px] text-[#464742] mt-1">{{ w.data?.description }}</div>
                    </div>
                  </div>
                  <div v-else class="space-y-3">
                    <div class="h-4 bg-[#eae8e3]/60 rounded w-1/3"></div>
                    <div class="h-3 bg-[#eae8e3]/60 rounded w-1/4"></div>
                    <div class="h-3 bg-[#f5f3f0] rounded w-full"></div>
                    <div class="h-3 bg-[#f5f3f0] rounded w-5/6"></div>
                  </div>
                </div>

                <div
                  v-if="!store.current"
                  class="font-[JetBrains_Mono] text-[11px] tracking-[0.06em] text-[#8a8a87] py-12 text-center border border-dashed border-[#c7c7c0] rounded-[10px]"
                >
                  预览加载中…
                </div>
              </template>

              <!-- Accent line preview for right panel -->
              <div
                v-if="store.current?.renderSettings?.accentColor"
                class="pt-6 border-t border-[#eae8e3] flex items-center gap-3"
              >
                <span
                  class="font-[JetBrains_Mono] text-[10px] tracking-[0.12em] uppercase text-[#8a8a87]"
                  >{{ t('editor.accent') }}</span
                >
                <span
                  class="w-6 h-6 rounded-full border border-black/10"
                  :style="{ background: store.current.renderSettings.accentColor }"
                ></span>
                <span class="font-[JetBrains_Mono] text-[11px]">{{
                  store.current.renderSettings.accentColor
                }}</span>
              </div>
            </div>
          </div>
        </div>

        <!-- Floating vertical toolbar -->
        <div class="hidden sm:flex absolute right-3 top-1/2 -translate-y-1/2 z-10 flex-col items-center gap-1 bg-white border border-[#e8e6e1] rounded-lg shadow-sm py-2 px-1">
          <button @click="setZoom(10)" class="w-8 h-8 flex items-center justify-center rounded hover:bg-[#f2f2f0] text-[#555]" title="放大">
            <span class="material-symbols-outlined text-[17px]">zoom_in</span>
          </button>
          <button @click="setZoom(-10)" class="w-8 h-8 flex items-center justify-center rounded hover:bg-[#f2f2f0] text-[#555]" title="缩小">
            <span class="material-symbols-outlined text-[17px]">zoom_out</span>
          </button>
          <span class="text-[10px] text-[#999] tabular-nums w-8 text-center">{{ zoom }}</span>
          <div class="w-5 h-px bg-[#e8e6e1] my-1"></div>
          <button @click="preview" class="w-8 h-8 flex items-center justify-center rounded hover:bg-[#f2f2f0] text-[#555]" title="刷新预览">
            <span class="material-symbols-outlined text-[17px]">refresh</span>
          </button>
          <button @click="shareOpen = true" class="w-8 h-8 flex items-center justify-center rounded hover:bg-[#f2f2f0] text-[#555]" title="分享">
            <span class="material-symbols-outlined text-[17px]">ios_share</span>
          </button>
          <button @click="exportPdf" class="w-8 h-8 flex items-center justify-center rounded hover:bg-[#f2f2f0] text-[#555]" title="导出 PDF">
            <span class="material-symbols-outlined text-[17px]">download</span>
          </button>
        </div>

        <!-- Bottom zoom bar mobile -->
        <div
          class="lg:hidden h-10 shrink-0 bg-white border-t border-[#eae8e3] flex items-center justify-between px-4"
        >
          <div class="flex items-center gap-2">
            <button
              @click="setZoom(-10)"
              class="w-8 h-8 rounded-full border border-[#eae8e3] flex items-center justify-center"
            >
              <span class="material-symbols-outlined text-[18px]">remove</span>
            </button>
            <span class="font-[JetBrains_Mono] text-[11px] w-12 text-center">{{ zoom }}%</span>
            <button
              @click="setZoom(10)"
              class="w-8 h-8 rounded-full border border-[#eae8e3] flex items-center justify-center"
            >
              <span class="material-symbols-outlined text-[18px]">add</span>
            </button>
          </div>
          <button
            @click="mobileSheetOpen = !mobileSheetOpen"
            class="font-[JetBrains_Mono] text-[11px] tracking-[0.06em] font-medium px-3 py-1.5 rounded-full border border-black bg-black text-white"
          >
            {{ t('editor.renderSettings') }}
          </button>
        </div>
      </section>

      <!-- Center Editor — 字段列表式编辑 -->
      <aside
        :class="[
          'order-2 w-[380px] shrink-0 bg-white border-r border-[#e8e6e1] flex flex-col overflow-hidden',
          isFocus ? 'opacity-40 pointer-events-none' : '',
        ]"
      >
        <div class="flex-1 overflow-y-auto custom-scroll">
          <!-- 布局选择 -->
          <div class="px-4 pt-4 pb-3 border-b border-[#f0f0ee]">
            <div class="text-[13px] font-medium text-[#1f2328] mb-3">布局</div>
            <div class="grid grid-cols-3 gap-2">
              <button
                v-for="l in layouts"
                :key="l.key"
                @click="pickLayout(l.key)"
                :class="[
                  'h-12 rounded-md border flex items-center justify-center gap-1.5 text-[12px] transition-colors',
                  activeLayout === l.key
                    ? 'border-[#1f2328] bg-[#f7f7f5] text-[#1f2328] font-medium'
                    : 'border-[#e8e6e1] bg-white text-[#777] hover:border-[#bbb]',
                ]"
              >
                <span class="w-2 h-2 rounded-full bg-current"></span>{{ l.label }}
              </button>
            </div>
          </div>

          <div v-if="activeSection" class="pb-4">
            <!-- 资料 / 头像 -->
            <template v-if="activeSection.type === 'profile'">
              <div class="px-4 pt-4 pb-3 border-b border-[#f0f0ee]">
                <div class="text-[13px] font-medium text-[#1f2328] mb-3">资料</div>
                <div class="h-20 rounded-md border border-[#e8e6e1] bg-[#fafaf9] flex items-center gap-3 px-3">
                  <div class="w-14 h-14 rounded bg-[#eceae5] overflow-hidden flex items-center justify-center shrink-0">
                    <img
                      v-if="activeSection.data?.avatarUrl && activeSection.data?.showAvatar !== false"
                      :src="activeSection.data.avatarUrl"
                      alt="头像"
                      class="w-full h-full object-cover"
                    />
                    <span v-else class="material-symbols-outlined text-[26px] text-[#b7b7b2]">person</span>
                  </div>
                  <div class="flex items-center gap-1">
                    <input ref="avatarInput" type="file" accept="image/*" class="hidden" @change="onAvatarPicked" />
                    <button
                      @click="avatarInput?.click()"
                      :disabled="avatarUploading"
                      class="w-8 h-8 flex items-center justify-center rounded border border-[#e3e3e0] bg-white hover:border-[#1f2328] text-[#555]"
                      title="上传头像"
                    >
                      <span class="material-symbols-outlined text-[16px]">{{ avatarUploading ? 'hourglass_top' : 'upload' }}</span>
                    </button>
                    <button
                      @click="toggleProfileField(activeSection, 'avatarUrl')"
                      class="w-8 h-8 flex items-center justify-center rounded hover:bg-[#f2f2f0] text-[#555]"
                      :title="isFieldHidden(activeSection, 'avatarUrl') ? '显示头像' : '隐藏头像'"
                    >
                      <span class="material-symbols-outlined text-[16px]">{{
                        isFieldHidden(activeSection, 'avatarUrl') ? 'visibility_off' : 'visibility'
                      }}</span>
                    </button>
                  </div>
                  <span class="text-[12px] text-[#999]">{{ avatarUploading ? '上传中…' : '头像' }}</span>
                </div>
              </div>

              <!-- 基础字段 -->
              <div class="px-4 pt-4">
                <div class="text-[13px] font-medium text-[#1f2328] mb-2">基础字段</div>
                <div class="space-y-1.5">
                  <div
                    v-for="f in profileFields"
                    :key="f.key"
                    class="group flex items-center gap-2 h-11 px-2 rounded-md border border-[#e8e6e1] bg-white hover:border-[#c9c9c5] transition-colors"
                  >
                    <span class="material-symbols-outlined text-[15px] text-[#c2c2bd] cursor-grab shrink-0">drag_indicator</span>
                    <span class="text-[12px] text-[#555] w-[62px] shrink-0">{{ f.label }}</span>
                    <input
                      :value="activeSection.data?.[f.key] || ''"
                      @input="updateField(activeSection.id, f.key, ($event.target as HTMLInputElement).value)"
                      :placeholder="f.placeholder"
                      class="flex-1 min-w-0 h-8 px-1 text-[12px] text-[#1f2328] bg-transparent border-none focus:outline-none placeholder-[#c2c2bd]"
                    />
                    <button
                      @click="toggleProfileField(activeSection, f.key)"
                      class="w-6 h-6 flex items-center justify-center rounded text-[#8a8a87] hover:bg-[#f2f2f0] shrink-0"
                      :title="isFieldHidden(activeSection, f.key) ? '显示' : '隐藏'"
                    >
                      <span class="material-symbols-outlined text-[15px]">{{
                        isFieldHidden(activeSection, f.key) ? 'visibility_off' : 'visibility'
                      }}</span>
                    </button>
                    <button
                      @click="clearProfileField(activeSection, f.key)"
                      class="w-6 h-6 flex items-center justify-center rounded text-[#c2c2bd] hover:text-[#ba1a1a] hover:bg-[#f2f2f0] shrink-0 opacity-0 group-hover:opacity-100"
                      title="清空字段"
                    >
                      <span class="material-symbols-outlined text-[15px]">delete</span>
                    </button>
                  </div>
                </div>
              </div>
            </template>

            <!-- 列表型模块：工作 / 教育 / 项目 / 技能 -->
            <template v-else-if="isListSection(activeSection)">
              <div class="px-4 pt-4">
                <div class="flex items-center justify-between mb-2">
                  <div class="text-[13px] font-medium text-[#1f2328]">{{ displayTitle(activeSection) }}</div>
                  <span class="text-[11px] text-[#999]">{{ itemList(activeSection).length }} 项</span>
                </div>
                <div class="space-y-2">
                  <div
                    v-for="(item, idx) in itemList(activeSection)"
                    :key="idx"
                    class="rounded-md border border-[#e8e6e1] bg-white p-3 space-y-2"
                  >
                    <div class="flex items-center justify-between">
                      <span class="text-[12px] font-medium text-[#777]">条目 {{ idx + 1 }}</span>
                      <button
                        @click="removeItem(activeSection, idx)"
                        class="w-6 h-6 flex items-center justify-center rounded text-[#c2c2bd] hover:text-[#ba1a1a] hover:bg-[#f2f2f0]"
                        title="删除条目"
                      >
                        <span class="material-symbols-outlined text-[15px]">delete</span>
                      </button>
                    </div>
                    <!-- 技能：分类下拉 + 技能标签列表 -->
                    <template v-if="activeSection.type === 'skill'">
                      <div class="flex items-center gap-2">
                        <span class="text-[12px] text-[#777] w-[52px] shrink-0">分类</span>
                        <select
                          :value="item.category || 'other'"
                          @change="updateItem(activeSection, idx, 'category', ($event.target as HTMLSelectElement).value)"
                          class="flex-1 h-8 px-2 text-[12px] text-[#1f2328] bg-[#fafaf9] border border-[#eee] rounded focus:outline-none focus:border-[#bbb]"
                        >
                          <option v-for="opt in skillCategoryOptions" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
                        </select>
                      </div>
                      <div class="space-y-1">
                        <div v-for="(nm, si) in skillNames(item)" :key="si" class="flex items-center gap-1.5">
                          <span class="text-[12px] text-[#777] w-[52px] shrink-0">{{ si === 0 ? '技能' : '' }}</span>
                          <input
                            :value="nm"
                            @input="setSkillName(activeSection, idx, si, ($event.target as HTMLInputElement).value)"
                            placeholder="技能名称"
                            class="flex-1 h-8 px-2 text-[12px] text-[#1f2328] bg-[#fafaf9] border border-[#eee] rounded focus:outline-none focus:border-[#bbb]"
                          />
                          <button @click="removeSkillName(activeSection, idx, si)" class="w-6 h-6 flex items-center justify-center text-[#c2c2bd] hover:text-[#ba1a1a]">
                            <span class="material-symbols-outlined text-[15px]">close</span>
                          </button>
                        </div>
                        <button @click="addSkillName(activeSection, idx)" class="text-[11px] text-[#666] hover:text-[#1f2328] flex items-center gap-1 pl-[60px]">
                          <span class="material-symbols-outlined text-[14px]">add</span>添加技能
                        </button>
                      </div>
                    </template>

                    <!-- 普通字段 -->
                    <template v-else>
                      <div v-for="f in itemFieldLabels[activeSection.type]" :key="f.key" class="flex items-center gap-2">
                        <span class="text-[12px] text-[#777] w-[52px] shrink-0">{{ f.label }}</span>
                        <input
                          :value="item[f.key] || ''"
                          @input="updateItem(activeSection, idx, f.key, ($event.target as HTMLInputElement).value)"
                          :placeholder="f.placeholder"
                          class="flex-1 min-w-0 h-8 px-2 text-[12px] text-[#1f2328] bg-[#fafaf9] border border-[#eee] rounded focus:outline-none focus:border-[#bbb]"
                        />
                      </div>
                      <!-- 工作/项目：描述数组逐条编辑 -->
                      <div v-if="activeSection.type === 'work' || activeSection.type === 'project'" class="space-y-1 pt-1">
                        <div class="text-[11px] text-[#888]">工作内容</div>
                        <div v-for="(line, li) in descList(item)" :key="li" class="flex items-start gap-1.5">
                          <textarea
                            :value="line"
                            @input="setDescLine(activeSection, idx, li, ($event.target as HTMLTextAreaElement).value)"
                            rows="2"
                            placeholder="描述一条工作内容"
                            class="flex-1 min-w-0 p-2 text-[12px] text-[#1f2328] bg-[#fafaf9] border border-[#eee] rounded focus:outline-none focus:border-[#bbb] resize-none"
                          ></textarea>
                          <button @click="removeDescLine(activeSection, idx, li)" class="w-6 h-8 flex items-center justify-center text-[#c2c2bd] hover:text-[#ba1a1a]">
                            <span class="material-symbols-outlined text-[15px]">close</span>
                          </button>
                        </div>
                        <button @click="addDescLine(activeSection, idx)" class="text-[11px] text-[#666] hover:text-[#1f2328] flex items-center gap-1">
                          <span class="material-symbols-outlined text-[14px]">add</span>添加一条
                        </button>
                      </div>
                    </template>
                  </div>
                  <button
                    @click="addItem(activeSection)"
                    class="w-full h-9 rounded-md border border-dashed border-[#c7c7c0] text-[12px] text-[#666] hover:border-[#1f2328] hover:text-[#1f2328] flex items-center justify-center gap-1"
                  >
                    <span class="material-symbols-outlined text-[15px]">add</span> 添加条目
                  </button>
                </div>
              </div>
            </template>

            <!-- 自我评价：富文本 -->
            <template v-else-if="activeSection.type === 'introduction'">
              <div class="px-4 pt-4">
                <div class="text-[13px] font-medium text-[#1f2328] mb-2">自我评价</div>
                <div class="flex flex-wrap items-center gap-0.5 pb-2 border-b border-[#e8e6e1] text-[#444]">
                  <button @click="execCmd('bold')" class="w-7 h-7 rounded hover:bg-[#f0f0f0] font-semibold">B</button>
                  <button @click="execCmd('italic')" class="w-7 h-7 rounded hover:bg-[#f0f0f0] italic">I</button>
                  <button @click="execCmd('underline')" class="w-7 h-7 rounded hover:bg-[#f0f0f0] underline">U</button>
                  <span class="w-px h-4 bg-[#ddd] mx-1"></span>
                  <button @click="execCmd('insertUnorderedList')" class="w-7 h-7 rounded hover:bg-[#f0f0f0]"><span class="material-symbols-outlined text-[15px]">format_list_bulleted</span></button>
                  <button @click="execCmd('insertOrderedList')" class="w-7 h-7 rounded hover:bg-[#f0f0f0]"><span class="material-symbols-outlined text-[15px]">format_list_numbered</span></button>
                  <button class="ml-auto px-2.5 h-7 rounded-full bg-[#fff4e5] text-[#c46a00] text-[12px]">AI 润色</button>
                </div>
                <div
                  ref="richRef"
                  contenteditable="true"
                  class="min-h-[300px] outline-none pt-3 text-[13px] leading-[22px] text-[#222] rich-editor"
                  @input="onRichInput"
                ></div>
              </div>
            </template>

            <!-- 自定义模块 -->
            <template v-else>
              <div class="px-4 pt-4 space-y-3">
                <div class="flex items-center gap-2">
                  <span class="text-[12px] text-[#777] w-[52px]">标题</span>
                  <input
                    :value="activeSection.title"
                    @input="activeSection.title = ($event.target as HTMLInputElement).value"
                    class="flex-1 h-8 px-2 text-[12px] border border-[#e8e6e1] rounded focus:outline-none focus:border-[#bbb]"
                  />
                </div>
                <textarea
                  :value="JSON.stringify(activeSection.data, null, 2)"
                  @input="handleJsonInput"
                  rows="10"
                  class="w-full p-3 bg-[#fafaf9] border border-[#e8e6e1] rounded text-[12px] font-mono focus:outline-none focus:border-[#bbb]"
                ></textarea>
              </div>
            </template>
          </div>

          <div v-else class="p-8 text-center text-[13px] text-[#999]">请从左侧选择一个模块开始编辑</div>
        </div>

        <div class="p-3 border-t border-[#e8e6e1] bg-white space-y-2">
          <select
            :value="store.current?.templateId || ''"
            @change="switchTemplate(($event.target as HTMLSelectElement).value)"
            class="w-full h-8 px-2.5 bg-white border border-[#e3e3e0] rounded text-[12px] text-[#1f2328] focus:outline-none"
          >
            <option value="" disabled>简历模板</option>
            <option v-for="tpl in templates" :key="tpl.id" :value="tpl.id">{{ tpl.name }}</option>
          </select>
        </div>
      </aside>
    </main>

    <!-- Mobile: Left drawer as bottom sheet for sections -->
    <div v-if="!isPreview" class="md:hidden fixed bottom-0 inset-x-0 z-30 pointer-events-none">
      <div
        v-if="mobileSheetOpen"
        @click="mobileSheetOpen = false"
        class="absolute inset-0 bg-black/20 pointer-events-auto"
      ></div>
      <div
        :class="[
          'bg-[#fbf9f5] border-t border-[#c7c7c0] rounded-t-[16px] max-h-[68vh] flex flex-col pointer-events-auto transition-transform duration-300',
          mobileSheetOpen ? 'translate-y-0' : 'translate-y-[calc(100%-44px)]',
        ]"
      >
        <button
          @click="mobileSheetOpen = !mobileSheetOpen"
          class="h-11 flex items-center justify-center gap-2 border-b border-[#eae8e3] shrink-0"
        >
          <span class="w-8 h-1 rounded-full bg-[#c7c7c0]"></span>
          <span class="font-[JetBrains_Mono] text-[11px] tracking-[0.06em] font-medium">{{
            activeSection?.title || 'Sections'
          }}</span>
          <span class="material-symbols-outlined text-[18px]">{{
            mobileSheetOpen ? 'expand_more' : 'expand_less'
          }}</span>
        </button>
        <div class="overflow-auto p-4 space-y-3 flex-1">
          <div class="flex gap-2 overflow-x-auto pb-2">
            <button
              v-for="s in store.current?.sections || []"
              :key="s.id + '_m'"
              @click="activeId = s.id; mobileSheetOpen = true"
              :class="[
                'px-3 py-1.5 rounded-full text-[13px] font-medium whitespace-nowrap border',
                activeId === s.id
                  ? 'bg-black text-white border-black'
                  : 'bg-white border-[#eae8e3] text-black',
              ]"
            >
              {{ s.title }}
            </button>
          </div>
          <template v-if="activeSection">
            <div class="space-y-3">
              <input
                :value="activeSection.data?.institution || activeSection.data?.name || ''"
                @input="
                  updateField(
                    activeSection.id,
                    activeSection.type === 'profile' ? 'name' : 'institution',
                    ($event.target as HTMLInputElement).value
                  )
                "
                class="w-full h-[38px] px-3 bg-white rounded-[10px] border border-[#c7c7c0] text-[14px]"
                :placeholder="activeSection.title"
              />
              <textarea
                :value="activeSection.data?.description || activeSection.data?.summary || ''"
                @input="
                  updateField(
                    activeSection.id,
                    'description',
                    ($event.target as HTMLTextAreaElement).value
                  )
                "
                rows="3"
                class="w-full p-3 bg-white rounded-[10px] border border-[#c7c7c0] text-[13px] resize-none"
                placeholder="Description"
              ></textarea>
            </div>
          </template>
        </div>
      </div>
    </div>

    <!-- Mobile Typography BottomSheet (b51102 reserved) -->
    <div
      v-if="mobileSheetOpen"
      class="lg:hidden fixed inset-0 z-40 flex items-end justify-center p-4 pointer-events-none"
    >
      <!-- duplicate sheet for RenderSettings when not in section mode - we reuse same toggle, so hide -->
    </div>

    <!-- Share Atelier Modal -->
    <AtModal v-model="shareOpen">
      <div class="flex items-center justify-between mb-5">
        <div>
          <h3 class="font-[Newsreader] text-[18px] font-semibold leading-none text-black">
            分享设置
          </h3>
          <p class="font-[JetBrains_Mono] text-[11px] tracking-[0.06em] text-[#8a8a87] mt-1">
            Share — hairline · pill
          </p>
        </div>
        <button
          @click="shareOpen = false"
          class="w-8 h-8 rounded-full border border-[#eae8e3] flex items-center justify-center hover:border-black transition-colors"
        >
          <span class="material-symbols-outlined text-[18px]">close</span>
        </button>
      </div>

      <div class="space-y-5">
        <!-- 隐藏联系方式 -->
        <label
          class="flex items-center justify-between gap-3 py-3 border-y border-[#eae8e3] cursor-pointer"
        >
          <span
            class="font-[JetBrains_Mono] text-[11px] tracking-[0.06em] font-medium uppercase text-black"
            >隐藏联系方式</span
          >
          <input type="checkbox" v-model="shareHideContact" class="w-4 h-4 accent-black" />
        </label>

        <!-- 过期时间 -->
        <div class="space-y-1.5">
          <label
            class="block font-[JetBrains_Mono] text-[11px] tracking-[0.06em] font-medium uppercase text-black"
            >过期时间</label
          >
          <input
            type="date"
            v-model="shareExpiresAt"
            class="w-full h-[38px] px-3 bg-white rounded-[10px] border border-[#c7c7c0] font-[Inter] text-[14px] text-black placeholder-[#8a8a87] focus:outline-none focus:border-black focus:[border-width:1.5px] transition-colors"
          />
          <p class="font-[JetBrains_Mono] text-[10px] leading-4 text-[#8a8a87]">
            留空为永久有效 · 格式 YYYY-MM-DD
          </p>
        </div>

        <!-- 分享链接 -->
        <div v-if="shareData" class="space-y-2">
          <label
            class="block font-[JetBrains_Mono] text-[11px] tracking-[0.06em] font-medium uppercase text-black"
            >分享链接</label
          >
          <div class="flex items-center gap-2">
            <div
              class="flex-1 h-9 px-3 bg-[#f5f3f0] border border-[#eae8e3] rounded-[10px] font-[JetBrains_Mono] text-[12px] text-black flex items-center truncate overflow-hidden select-all"
            >
              {{ shareUrl }}
            </div>
            <button
              @click="copyShareLink"
              class="h-9 px-4 rounded-full bg-white border border-[#c7c7c0] font-[JetBrains_Mono] text-[11px] tracking-[0.06em] font-medium text-black hover:border-black hover:bg-[#f5f3f0] transition-colors shrink-0"
            >
              复制
            </button>
          </div>
          <p class="font-[JetBrains_Mono] text-[10px] text-[#8a8a87]">
            任何人可通过此链接只读访问（公开 HTML）
          </p>
        </div>
        <div
          v-else
          class="py-4 text-center font-[JetBrains_Mono] text-[11px] tracking-[0.06em] text-[#8a8a87] border border-dashed border-[#c7c7c0] rounded-[10px]"
        >
          尚未创建分享
        </div>

        <!-- 操作 -->
        <div class="flex gap-2 pt-2">
          <button
            @click="createShare"
            :disabled="shareLoading"
            class="flex-1 h-9 rounded-full bg-black text-white font-[JetBrains_Mono] text-[11px] tracking-[0.06em] font-medium hover:opacity-90 disabled:opacity-50 transition-opacity flex items-center justify-center gap-2"
          >
            <span
              v-if="shareLoading"
              class="w-3 h-3 border-2 border-white/30 border-t-white rounded-full animate-spin"
            ></span>
            <span>{{ shareData ? '轮换链接' : '创建分享' }}</span>
          </button>
          <button
            v-if="shareData"
            @click="closeShare"
            :disabled="shareLoading"
            class="h-9 px-5 rounded-full border border-[#c7c7c0] bg-white font-[JetBrains_Mono] text-[11px] tracking-[0.06em] font-medium text-[#464742] hover:border-black hover:text-black disabled:opacity-50 transition-colors"
          >
            关闭分享
          </button>
        </div>
        <p class="font-[JetBrains_Mono] text-[10px] leading-4 text-[#8a8a87] text-center">
          创建/轮换 调用 POST /resumes/{id}/share · 关闭调用 DELETE
        </p>
      </div>
    </AtModal>

    <!-- Local toast for Editor (outside AtelierLayout) -->
    <Transition name="toast">
      <div
        v-if="toastState.text"
        class="fixed bottom-6 left-1/2 -translate-x-1/2 bg-black text-white text-[13px] px-4 py-2 rounded-full shadow-xl z-50"
      >
        {{ toastState.text }}
      </div>
    </Transition>
  </div>
</template>

<style scoped>
  .custom-scroll::-webkit-scrollbar {
    width: 6px;
    height: 6px;
  }
  .custom-scroll::-webkit-scrollbar-thumb {
    background: #c7c7c0;
    border-radius: 9999px;
  }
  .shadow-paper {
    box-shadow:
      0px 4px 24px rgba(0, 0, 0, 0.04),
      0px 2px 8px rgba(0, 0, 0, 0.02);
  }
  .material-symbols-outlined {
    font-variation-settings:
      'FILL' 0,
      'wght' 300,
      'GRAD' 0,
      'opsz' 20;
  }
  .toast-enter-active {
    transition: all 200ms cubic-bezier(0.16, 1, 0.3, 1);
  }
  .toast-leave-active {
    transition: all 180ms ease;
  }
  .toast-enter-from {
    opacity: 0;
    transform: translate(-50%, 8px);
  }
  .toast-leave-to {
    opacity: 0;
    transform: translate(-50%, 4px);
  }
</style>

<script setup lang="ts">
import {ref,computed,onMounted} from 'vue'
import {ElButton,ElInput,ElSelect,ElOption,ElTag,ElMessage,ElMessageBox,ElTooltip,ElPagination} from 'element-plus'
import {Plus,Search,Refresh} from '@element-plus/icons-vue'
import {useSession} from '../session'
import DictionaryForm from './DictionaryForm.vue'
import {dictionaryPath,itemPath,type DictionaryType,type DictionaryItem} from './dictionary'

const auth=useSession()
const writable=computed(()=>auth.user?.permissions.includes('dict:write'))
const types=ref<DictionaryType[]>([]),items=ref<DictionaryItem[]>([])
const typeQuery=ref(''),keyword=ref(''),status=ref(''),active=ref(''),page=ref(1)
const form=ref<InstanceType<typeof DictionaryForm>>()
const loading=ref(false),busy=ref(false),error=ref('')
const group=computed(()=>types.value.find(t=>t.code===active.value))
const canEdit=computed(()=>writable.value&&group.value?.enabled&&!busy.value&&!loading.value&&!error.value)
const matches=(r:DictionaryType|DictionaryItem,q:string)=>(r.name+' '+r.code).toLowerCase().includes(q.trim().toLowerCase())
const visibleTypes=computed(()=>types.value.filter(t=>matches(t,typeQuery.value)))
const results=computed(()=>items.value.filter(i=>matches(i,keyword.value)&&(!status.value||String(i.enabled)===status.value)))
const rows=computed(()=>results.value.slice((page.value-1)*10,page.value*10))
const nextSort=(list:DictionaryItem[]|DictionaryType[])=>(list.at(-1)?.sort||0)+10
function clearFilters(){keyword.value=status.value='';page.value=1}
async function load(code=active.value,reload=true){
  if(loading.value)return
  loading.value=true
  items.value=[]
  error.value=''
  try{
    if(reload)types.value=await auth.api<DictionaryType[]>(dictionaryPath)
    const next=types.value.find(t=>t.code===code)?.code||types.value[0]?.code||''
    if(next!==active.value)clearFilters()
    active.value=next
    items.value=next?await auth.api<DictionaryItem[]>(itemPath(next)):[]
    page.value=Math.min(page.value,Math.max(1,Math.ceil(results.value.length/10)))
  }catch(e){error.value=(e as Error).message;items.value=[]}
  finally{loading.value=false}
}
async function saved(code:string){
  typeQuery.value=''
  clearFilters()
  await load(code)
}
async function mutate(row:DictionaryType|DictionaryItem,remove=false){
  if(busy.value||loading.value)return
  const isType='count' in row
  const action=remove?'删除':row.enabled?'停用':'启用'
  const label=isType?'字典类型':'字典项'
  const note=remove?'删除后无法撤销。':row.enabled?
    (isType?'本类型下的全部选项将停止供新业务使用，已有记录仍保留。':'已有记录仍显示原名称，新业务不再提供此选项。'):'启用后可继续使用。'
  const path=isType?dictionaryPath:itemPath(active.value)
  busy.value=true
  try{
    const confirmed=await ElMessageBox.confirm(action+'“'+row.name+'”？'+note,action+label,
      {type:remove||row.enabled?'warning':'info',cancelButtonText:'取消',confirmButtonText:'确认'+action}).then(()=>true,()=>false)
    if(!confirmed)return
    const payload={code:row.code,version:row.version}
    await auth.api(path+(remove?'/delete':'/update'),remove?payload:{...payload,name:row.name,sort:row.sort,enabled:!row.enabled})
    ElMessage.closeAll('success')
    ElMessage.success(label+'已'+action)
    if(remove&&isType)typeQuery.value=''
    await load()
  }catch(e){ElMessage.error((e as Error).message);await load()}
  finally{busy.value=false}
}
onMounted(()=>load())
</script>
<template>
  <main class="fleet">
    <div class="iam-title"><h2>数据字典</h2>
      <div>
        <ElButton :icon="Refresh" :loading="loading" :disabled="busy" @click="load()">刷新</ElButton>
        <ElButton v-if="writable" :icon="Plus" type="primary" :disabled="loading||busy" @click="form?.show(undefined,undefined,nextSort(types))">新增类型</ElButton>
      </div>
    </div>
    <div class="dictionary-layout">
      <section class="panel directory">
        <h3>字典类型 <small>{{types.length}}</small></h3>
        <ElInput v-model="typeQuery" :prefix-icon="Search" clearable placeholder="查找类型名称或编码" aria-label="筛选字典类型"/>
        <div class="type-list">
          <button v-for="t in visibleTypes" :key="t.code" :aria-pressed="active===t.code" :disabled="loading||busy" @click="load(t.code,false)">
            <span><b>{{t.name}}</b><small>{{t.code}}</small></span>
            <span class="count">{{t.enabled?t.count:'停用'}}</span>
          </button>
          <p v-if="!loading&&!visibleTypes.length" class="muted">未找到字典类型</p>
        </div>
      </section>
      <section class="panel content">
        <p v-if="error" role="alert">{{error}} <ElButton link @click="load()">重试</ElButton></p>
        <template v-else-if="group">
          <div class="type-title">
            <h3>{{group.name}} <ElTag v-if="group.builtin" size="small" type="info">内置</ElTag></h3>
            <div v-if="writable" class="actions">
              <ElButton v-if="!group.builtin" link :disabled="busy||loading" type="primary" @click="form?.show(undefined,group)">编辑类型</ElButton>
              <ElButton link type="primary" :disabled="busy||loading" @click="mutate(group)">{{group.enabled?'停用类型':'启用类型'}}</ElButton>
              <ElTooltip v-if="!group.builtin" :disabled="!group.count" content="请先清空字典项">
                <span><ElButton link type="danger" :disabled="!!group.count||busy||loading" @click="mutate(group,true)">删除类型</ElButton></span>
              </ElTooltip>
            </div>
          </div>
          <p class="muted">{{group.enabled?'已引用的字典项只可切换启停状态，历史记录保留原名称。':'类型已停用。重新启用后可维护字典项。'}}</p>
          <div class="filters">
            <ElInput v-model="keyword" :prefix-icon="Search" clearable placeholder="查找字典项名称或编码" aria-label="筛选字典项" @input="page=1"/>
            <ElSelect v-model="status" clearable placeholder="全部状态" aria-label="筛选状态" @change="page=1">
              <ElOption label="启用" value="true"/><ElOption label="停用" value="false"/>
            </ElSelect>
            <ElButton v-if="writable" type="primary" :icon="Plus" :disabled="!canEdit" style="margin-left:auto" @click="form?.show(group,undefined,nextSort(items))">新增字典项</ElButton>
          </div>
          <div class="access-grid">
            <table>
              <thead><tr><th>显示名称</th><th>编码</th><th>排序</th><th>引用数</th><th>状态</th><th v-if="writable">操作</th></tr></thead>
              <tbody><tr v-for="r in rows" :key="r.code">
                <td><b>{{r.name}}</b></td><td>{{r.code}}</td><td>{{r.sort}}</td><td>{{r.uses}}</td>
                <td><span class="fish-status" :class="{ACTIVE:r.enabled&&group.enabled}">{{!group.enabled?'类型停用':r.enabled?'启用':'停用'}}</span></td>
                <td v-if="writable">
                  <ElButton link type="primary" :disabled="!canEdit||r.uses>0" @click="form?.show(group,r)">编辑</ElButton>
                  <ElButton link type="primary" :disabled="!canEdit" @click="mutate(r)">{{r.enabled?'停用':'启用'}}</ElButton>
                  <ElButton v-if="!r.builtin" link type="danger" :disabled="!canEdit||r.uses>0" @click="mutate(r,true)">删除</ElButton>
                </td>
              </tr></tbody>
            </table>
            <p v-if="loading">正在加载…</p><p v-else-if="!rows.length">{{items.length?'没有匹配的字典项':'尚未添加字典项'}}</p>
          </div>
          <footer>共 {{results.length}} 项<ElPagination v-if="results.length>10" v-model:current-page="page" :page-size="10" layout="prev,pager,next" :total="results.length"/></footer>
        </template>
      </section>
    </div>
    <DictionaryForm v-if="writable" ref="form" @saved="saved"/>
  </main>
</template>
<style scoped>
.dictionary-layout{display:grid;grid-template-columns:252px minmax(0,1fr);gap:18px;align-items:start}
.directory{padding:18px 14px}
.directory h3{margin:0 4px 14px}
.directory small{color:var(--fish-muted);font-size:12px;font-weight:400}
.type-list{margin-top:14px;max-height:calc(100vh - 310px);overflow:auto}
.type-list button{display:flex;align-items:center;text-align:left;width:100%;gap:8px;border:0;border-radius:6px;background:transparent;color:inherit;cursor:pointer;padding:13px 10px;font:inherit;overflow-wrap:anywhere}
.type-list button:hover{background:#f3f7fa}
.type-list button[aria-pressed=true]{color:var(--fish-action);background:#e8f2ff}
.type-list small{display:block;margin-top:5px}
.count{margin-left:auto;border-radius:12px;background:white;color:var(--fish-muted);font-size:12px;min-width:24px;text-align:center;line-height:22px;white-space:nowrap}
.type-title,.actions{display:flex;align-items:center;gap:12px}
.type-title{justify-content:space-between;margin-bottom:8px}
.type-title h3{overflow-wrap:anywhere}
.actions{flex-shrink:0}
.actions .el-button+.el-button{margin-left:0}
.content{min-width:0}
.content .filters .el-input{width:240px}
.content th:last-child{width:155px}
.content th{white-space:nowrap}
.content td{max-width:190px}
</style>

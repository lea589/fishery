<script setup lang="ts">
import {computed,ref,onMounted} from 'vue'
import {ElButton,ElInput,ElMessage,ElMessageBox,ElPagination,ElTag,ElTooltip} from 'element-plus'
import {Plus,Search,Refresh} from '@element-plus/icons-vue'
import {names,useCatalog,type Role} from './access'
import RoleForm from './RoleForm.vue'
import {useSession} from '../session'
const auth=useSession()
const {catalog,problem,refresh}=useCatalog()
const editor=ref<InstanceType<typeof RoleForm>>()
const keyword=ref(''),loading=ref(false),page=ref(1)
const matches=computed(()=>{
  const q=keyword.value.trim().toLowerCase()
  return catalog.value.roles.filter(r=>[r.name,r.code,names(catalog.value.permissions,r.permissions)]
    .some(value=>value.toLowerCase().includes(q)))
})
const rows=computed(()=>matches.value.slice((page.value-1)*10,page.value*10))
function preset(r:Role){return ['ADMIN','OWNER','STAFF'].includes(r.code)}
async function reload(){
  loading.value=true
  try{
    await refresh()
    page.value=Math.max(1,Math.min(page.value,Math.ceil(matches.value.length/10)))
  }finally{loading.value=false}
}
async function saved(created:boolean){
  if(!created)return reload()
  keyword.value=''
  await reload()
  page.value=Math.max(1,Math.ceil(matches.value.length/10))
}
async function remove(role:Role){
  if(loading.value||preset(role)||role.members)return
  const confirmed=await ElMessageBox.confirm('删除“'+role.name+'”（'+role.code+'）后将同时移除该角色的权限配置。此操作无法撤销。',
    '删除角色',{type:'warning',confirmButtonText:'确认删除',cancelButtonText:'取消',confirmButtonClass:'el-button--danger'}).then(()=>true,()=>false)
  if(!confirmed)return
  loading.value=true
  try{
    await auth.api('/access/roles/'+role.id+'/delete',{version:role.version})
    ElMessage.success('已删除角色')
  }catch(e){ElMessage.error((e as Error).message)}
  finally{await reload()}
}
onMounted(reload)
</script>
<template>
  <main class="fleet">
    <div class="iam-title"><h2>角色权限</h2>
      <ElButton type="primary" :icon="Plus" :disabled="loading||!!problem" @click="editor?.edit()">新增角色</ElButton>
    </div>
    <section class="panel">
      <div class="filters">
        <ElInput v-model="keyword" clearable :prefix-icon="Search" aria-label="筛选角色" placeholder="搜索角色名称、编码或权限" @input="page=1"/>
        <ElButton :icon="Refresh" :loading="loading" @click="reload">刷新</ElButton>
      </div>
      <p v-if="problem" role="alert">{{problem}}</p>
      <div v-else class="access-grid">
        <table class="roles">
          <thead><tr><th>角色名称</th><th>角色编码</th><th>关联用户</th><th>功能权限</th><th>操作</th></tr></thead>
          <tbody><tr v-for="r in rows" :key="r.id">
            <td><b>{{r.name}}</b><ElTag v-if="preset(r)" size="small" type="info" effect="plain">内置</ElTag></td>
            <td>{{r.code}}</td><td>{{r.members}} 人</td>
            <td><div class="grants-list">
              <ElTag v-for="p in catalog.permissions.filter(p=>r.permissions.includes(p.id))" :key="p.id" effect="light">{{p.name}}</ElTag>
              <span class="muted" v-if="!r.permissions.length">未分配</span>
            </div></td>
            <td>
              <ElButton link type="primary" :disabled="loading" @click="editor?.edit(r)">{{r.code==='ADMIN'?'查看':'编辑权限'}}</ElButton>
              <ElTooltip v-if="!preset(r)" :disabled="!r.members" content="请先在用户管理中解除角色关联">
                <span class="delete"><ElButton link type="danger" :disabled="loading||r.members>0" @click="remove(r)">删除</ElButton></span>
              </ElTooltip>
            </td>
          </tr></tbody>
        </table>
        <p v-if="!rows.length">{{loading?'正在加载…':'没有匹配的角色'}}</p>
      </div>
      <footer v-if="!problem"><span>共 {{matches.length}} 个角色</span>
        <ElPagination v-if="matches.length>10" v-model:current-page="page" layout="prev,pager,next" :total="matches.length" :page-size="10"/>
      </footer>
    </section>
    <RoleForm ref="editor" :permissions="catalog.permissions" @saved="saved"/>
  </main>
</template>
<style scoped>
.roles{min-width:860px}
.roles th:first-child{width:21%}
.roles th:nth-child(2){width:16%}
.roles th:nth-child(3){width:110px}
.roles th:last-child{width:164px}
.roles b{margin-right:8px}
.grants-list{display:flex;flex-wrap:wrap;gap:6px}
.delete{margin-left:14px}
</style>

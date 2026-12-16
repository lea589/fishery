<script setup lang="ts">
import {ref,computed,onMounted} from 'vue'
import {ElButton,ElInput,ElTooltip,ElIcon} from 'element-plus'
import {Search,Plus,Refresh,ArrowRight,OfficeBuilding} from '@element-plus/icons-vue'
import {useSession} from '../session'
import DirectoryForm from './DirectoryForm.vue'
import {paths,useRemoval,type Org} from './directory'

const auth=useSession()
const writable=computed(()=>auth.user?.permissions.includes('directory:org:write'))
const form=ref<InstanceType<typeof DirectoryForm>>()
const orgs=ref<Org[]>([]),loading=ref(false),error=ref(''),keyword=ref('')
const collapsed=ref(new Set<string>())
const rows=computed(()=>{
  const q=keyword.value.trim().toLowerCase()
  const byParent=new Map<string|null,Org[]>()
  for(const org of orgs.value){
    const children=byParent.get(org.parentId)||[]
    children.push(org)
    byParent.set(org.parentId,children)
  }
  const visible=new Set<string>()
  if(q){
    const matched=new Set(orgs.value.filter(o=>o.name.toLowerCase().includes(q)).map(o=>o.id))
    for(const o of paths(orgs.value))if(matched.has(o.id))o.ids.forEach(id=>visible.add(id))
  }
  const result:{org:Org;depth:number;children:number}[]=[]
  function visit(parent:string|null,depth:number){
    for(const org of byParent.get(parent)||[]){
      if(q&&!visible.has(org.id))continue
      const children=byParent.get(org.id)?.length||0
      result.push({org,depth,children})
      if(children&&(q||!collapsed.value.has(org.id)))visit(org.id,depth+1)
    }
  }
  visit(null,0)
  return result
})
function toggle(id:string){
  if(!collapsed.value.delete(id))collapsed.value.add(id)
}
async function load(){
  loading.value=true
  error.value=''
  try{orgs.value=await auth.api<Org[]>('/access/orgs')}
  catch(e){error.value=(e as Error).message}
  finally{loading.value=false}
}
function saved(){keyword.value='';collapsed.value.clear();load()}
const remove=useRemoval(load)
onMounted(load)
</script>
<template>
  <main class="fleet">
    <div class="iam-title"><h2>机构管理</h2>
      <ElButton v-if="writable" type="primary" :icon="Plus" :disabled="loading||!!error" @click="form?.show()">新增机构</ElButton>
    </div>
    <section class="panel">
      <div class="filters">
        <ElInput v-model="keyword" placeholder="搜索机构名称" aria-label="搜索机构" :prefix-icon="Search" clearable/>
        <ElButton :icon="Refresh" :loading="loading" @click="load">刷新</ElButton>
        <span class="muted explain">仅统计直属账号和港口</span>
      </div>
      <p v-if="error" role="alert">{{error}}</p>
      <div v-else class="access-grid">
        <table>
          <thead><tr><th>机构名称</th><th>直属下级</th><th>直属账号</th><th>主管港口</th><th v-if="writable">操作</th></tr></thead>
          <tbody>
            <tr v-for="{org,depth,children} in rows" :key="org.id">
              <td><div class="org-name" :style="{paddingLeft:depth*24+'px'}">
                <button v-if="children" type="button" :disabled="!!keyword.trim()" :aria-label="'展开或收起'+org.name"
                  :aria-expanded="!!keyword.trim()||!collapsed.has(org.id)" @click="toggle(org.id)"><ElIcon><ArrowRight/></ElIcon></button>
                <span v-else class="space"/>
                <ElIcon><OfficeBuilding/></ElIcon><b>{{org.name}}</b>
              </div></td>
              <td>{{children}}</td><td>{{org.accounts}}</td>
              <td><RouterLink v-if="org.ports&&auth.user?.permissions.includes('directory:port')" :to="{path:'/ports',query:{orgId:org.id}}">{{org.ports}} 个</RouterLink><span v-else>{{org.ports}}</span></td>
              <td v-if="writable">
                <ElButton link type="primary" @click="form?.show(undefined,org.id)">新增下级</ElButton>
                <ElButton link type="primary" @click="form?.show(org)">编辑</ElButton>
                <ElTooltip :disabled="!(children||org.ports||org.accounts)" content="请先调整下级机构、所属账号和主管港口">
                  <span class="remove"><ElButton link type="danger" :disabled="!!(children||org.ports||org.accounts)" @click="remove(org)">删除</ElButton></span>
                </ElTooltip>
              </td>
            </tr>
          </tbody>
        </table>
        <p v-if="!rows.length">{{loading?'正在加载…':'没有匹配的机构'}}</p>
      </div>
      <footer v-if="!error">共 {{orgs.length}} 个机构</footer>
    </section>
    <DirectoryForm v-if="writable" ref="form" kind="orgs" :orgs="orgs" @saved="saved"/>
  </main>
</template>
<style scoped>
.explain{margin:0 0 0 auto;font-size:13px}
.org-name{display:flex;align-items:center;gap:7px;min-width:190px}
.org-name>.el-icon,a{color:var(--fish-action)}
.org-name button,.space{display:inline-flex;justify-content:center;align-items:center;flex:none;width:22px;height:24px}
.org-name button{background:transparent;border:0;cursor:pointer;color:var(--fish-muted)}
.org-name button[aria-expanded=true] .el-icon{transform:rotate(90deg)}
.remove{margin-left:12px}
th:last-child{width:208px}
</style>

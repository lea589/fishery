<script setup lang="ts">
import {computed,onMounted,ref} from 'vue'
import {ElButton,ElInput,ElSelect,ElOption,ElDrawer,ElMessage,ElTag} from 'element-plus'
import {Search,Plus,Download} from '@element-plus/icons-vue'
import {useRoute} from 'vue-router'
import {useSession} from '../session'
import Pager from '../system/Pager.vue'
import {download} from '../fleet/types'
import CrewForm from './CrewForm.vue'
import {state,dateTime,kindName,type Options,type Member,type RecordData,type Certificate} from './types'

const auth=useSession()
const can=(key:string)=>auth.user?.permissions.includes('crew:'+key)
const options=ref<Options>(),editor=ref<InstanceType<typeof CrewForm>>(),detail=ref<RecordData>()
const open=ref(false),loading=ref(false),exporting=ref(false),error=ref('')
const name=ref(''),number=ref(''),vessel=ref(String(useRoute().query.vessel||'')),page=ref(1),size=ref(10),total=ref(0),rows=ref<Member[]>([])
const member=computed(()=>detail.value?.member)
let filters={name:'',number:'',vessel:null as string|null},seq=0,detailSeq=0
async function load(next=1):Promise<void>{
  const n=++seq
  loading.value=true;error.value=''
  try{
    if(!options.value)options.value=await auth.api<Options>('/crew/options')
    const result=await auth.api<{items:Member[];total:number}>('/crew/search',{...filters,page:next,size:size.value})
    if(n!==seq)return
    if(!result.items.length&&next>1)return load(1)
    page.value=next;total.value=result.total;rows.value=result.items
  }catch(e){if(n===seq)error.value=(e as Error).message}
  finally{if(n===seq)loading.value=false}
}
function search(){
  filters={name:name.value.trim(),number:number.value.trim(),vessel:vessel.value||null}
  load()
}
async function inspect(id:string){
  const n=++detailSeq
  try{
    const data=await auth.api<RecordData>('/crew/'+id)
    if(n===detailSeq){detail.value=data;open.value=true}
  }catch(e){if(n===detailSeq){open.value=false;ElMessage.error((e as Error).message)}}
}
async function saved(id:string){
  await Promise.all([load(page.value),inspect(id)])
}
async function exportRows(){
  exporting.value=true
  try{
    const data=await auth.api<string>('/crew/export',filters)
    download('船员档案.csv',new Blob([String.fromCharCode(65279),data],{type:'text/csv;charset=utf-8'}))
  }catch(e){ElMessage.error((e as Error).message)}
  finally{exporting.value=false}
}
async function getFile(c:Certificate){
  try{
    const data=await auth.api<{name:string;content:string}>('/crew/'+member.value?.id+'/certificates/'+c.id+'/file',{})
    download(data.name,new Blob([Uint8Array.from(atob(data.content),x=>x.charCodeAt(0))]))
  }catch(e){ElMessage.error((e as Error).message)}
}
onMounted(search)
</script>
<template>
<main class="fleet">
  <div class="iam-title"><h2>船员管理</h2>
    <div>
      <ElButton v-if="can('export')" :icon="Download" :disabled="loading||!!error" :loading="exporting" @click="exportRows">导出脱敏列表</ElButton>
      <ElButton v-if="can('write')" :icon="Plus" type="primary" :disabled="!options?.ports.length" @click="editor?.show('create')">新增船员</ElButton>
    </div>
  </div>
  <section class="panel">
    <form class="filters" @submit.prevent="search">
      <ElInput v-model="name" placeholder="搜索船员姓名" :prefix-icon="Search" clearable maxlength="64" style="width:190px"/>
      <ElInput v-model="number" placeholder="完整证件号精确匹配" type="password" autocomplete="off" clearable maxlength="64" style="width:210px"/>
      <ElSelect v-model="vessel" placeholder="全部当前任职船舶" clearable filterable style="width:240px">
        <ElOption v-for="s in options?.vessels" :key="s.id" :label="s.code+' · '+s.name" :value="s.id"/>
      </ElSelect>
      <ElButton type="primary" native-type="submit" :loading="loading">查询</ElButton>
      <ElButton @click="name=number=vessel='';options=undefined;search()">重置</ElButton>
    </form>
    <p v-if="error" role="alert">{{error}}</p>
    <div v-else class="access-grid">
      <table class="iam-list"><thead><tr><th>姓名 / 登记港</th><th>证件信息</th><th>手机号</th><th>当前任职船舶</th><th>职务</th><th>保险到期日</th><th>操作</th></tr></thead>
        <tbody><tr v-for="r in rows" :key="r.id">
          <td><b>{{r.name}}</b><br><small>{{r.port}}</small></td>
          <td>{{r.docType}}<br><small>{{r.number}}</small></td><td>{{r.phone}}</td>
          <td>{{r.vessel||'—'}}</td><td>{{r.duty||'—'}}</td><td>{{r.insurance||'暂无记录'}}</td>
          <td><ElButton link type="primary" @click="inspect(r.id)">详情</ElButton></td>
        </tr></tbody>
      </table>
      <p v-if="!rows.length" class="empty">{{loading?'加载中…':!options?.ports.length?'暂未分配管辖港':'暂无符合条件的船员档案'}}</p>
      <Pager :total="total" :page="page" :size="size" :loading="loading" @page="load" @resize="size=$event;load()"/>
    </div>
  </section>
  <ElDrawer v-model="open" title="船员档案" size="810px" destroy-on-close @close="detailSeq++">
    <div v-if="detail&&member" class="detail">
      <div class="iam-title"><h2>{{member.name}}</h2><div>
        <ElButton v-if="can('sensitive')" @click="editor?.show('reveal',detail)">查看完整信息</ElButton>
        <ElButton v-if="can('write')&&member.registered" @click="editor?.show('edit',detail)">编辑船员</ElButton>
        <ElButton v-if="can('assign')&&member.registered" type="primary" @click="editor?.show('bind',detail)">绑定任职</ElButton>
      </div></div>
      <dl><dt>登记港</dt><dd>{{member.port}}</dd><dt>手机号</dt><dd>{{member.phone}}</dd>
        <dt>{{member.docType}}</dt><dd>{{member.number}}</dd><dt>保险到期</dt><dd>{{member.insurance||'暂无记录'}}</dd></dl>
      <div class="iam-title"><h3>适任与保险</h3>
        <ElButton v-if="can('certify')&&member.registered" :icon="Plus" @click="editor?.show('cert',detail)">登记证照</ElButton>
      </div>
      <p v-if="!detail.certs.length" class="muted">暂无证照，绑定前请登记适任证书和保险凭证。</p>
      <article v-for="c in detail.certs" :key="c.id">
        <div class="heading"><b>{{kindName(c.kind)}} · V{{c.revision}}　{{c.serial}}</b>
          <ElButton v-if="can('certify')&&member.registered" type="primary" link @click="getFile(c)">下载凭证</ElButton>
        </div>
        <p>{{c.issuer}}　{{c.start}} 至 {{c.end}}　<ElTag :type="state(detail,c)==='当前有效'?'success':'info'">{{state(detail,c)}}</ElTag></p>
        <p v-if="c.scope">{{c.scope.duty}} · {{c.scope.grade}}　总吨位 ≤ {{c.scope.tonnage}}　功率 ≤ {{c.scope.power}} 千瓦　{{c.scope.operations?.join('、')}}</p>
      </article>
      <h3>任职记录</h3>
      <div class="access-grid">
        <table class="iam-list"><thead><tr><th>渔船</th><th>职务</th><th>上船 / 下船时间</th><th>状态</th><th>操作</th></tr></thead>
          <tbody><tr v-for="job in detail.jobs" :key="job.id">
            <td>{{job.vessel}}</td><td>{{job.duty}}</td><td>{{dateTime(job.start)}}<br>{{job.end?dateTime(job.end):'未定'}}</td>
            <td><ElTag :type="job.state==='在船'?'success':'info'">{{job.state}}</ElTag></td>
            <td><ElButton link type="primary" v-if="can('assign')&&job.state==='在船'" @click="editor?.show('close',detail,job)">办理下船</ElButton></td>
          </tr></tbody>
        </table>
        <p v-if="!detail.jobs.length" class="muted">暂无管辖范围内的任职记录</p>
      </div>
    </div>
  </ElDrawer>
  <CrewForm v-if="options" ref="editor" :options="options" @saved="saved"/>
</main>
</template>
<style scoped>
small,.empty{color:var(--fish-muted)}
.empty{text-align:center;margin:48px auto}
dl{grid-template-columns:90px 1fr 90px 1fr;padding:18px;background:#f2f6fb;border-radius:8px}
dd{margin:0}
h3{font-size:16px}
article{border:1px solid var(--fish-line);border-radius:8px;padding:14px 16px;margin-bottom:12px;line-height:1.85;overflow-wrap:anywhere}
.heading{display:flex;justify-content:space-between}
.detail>h3{margin:24px 0 12px}
</style>

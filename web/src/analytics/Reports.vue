<script setup lang="ts">
import {computed,ref,onMounted,onBeforeUnmount} from 'vue'
import {ElButton,ElSelect,ElOption,ElDatePicker,ElPagination,ElTag,ElMessage,ElMessageBox} from 'element-plus'
import {Refresh,Download} from '@element-plus/icons-vue'
import {useSession} from '../session'
import {time} from '../system/access'

interface Filter{kind:string;start:string;end:string;port:number|null;type:string;operation:string}
interface Job{id:string;title:string;status:string;template:string;error?:string;created:string;revision:number
  scope:{area:string;filter:Filter;automatic:boolean}}
const session=useSession()
const revise=computed(()=>session.user?.permissions.includes('report:revise'))
const options=ref<{ports:{id:string;name:string}[];today:string}>()
const choices=[
  ['VOYAGE','出海台账','按实际出港日期统计，每航次一行，含审批和核销信息。'],
  ['ALERT','预警处置台账','按预警首发日期统计，关联工单的首次响应和归档时间。'],
  ['PENALTY','违规台账','按违规发生日期统计，保留撤销记录、净分值和最近整改状态。'],
  ['QUARTER','季度监管报表','每季首日自动汇总上季度数据。重算会保留原版，并生成新的 PDF。']
]
const states:Record<string,string>={QUEUED:'排队中',RUNNING:'生成中',DONE:'已完成',FAILED:'失败'}
const kind=ref('VOYAGE'),port=ref(''),dates=ref<string[]>([]),season=ref('')
const quarterly=computed(()=>kind.value==='QUARTER')
const periods=computed(()=>{
  if(!options.value)return []
  const [year,month]=options.value.today.split('-').map(Number)
  const now=year*4+Math.floor((month-1)/3)
  return Array.from({length:20},(_,i)=>{
    const q=now-i-1,y=Math.floor(q/4),m=q%4*3
    return {label:y+' 年第 '+(q%4+1)+' 季度',start:new Date(Date.UTC(y,m,1)).toISOString().slice(0,10),
      end:new Date(Date.UTC(y,m+3,0)).toISOString().slice(0,10)}
  })
})
const rows=ref<Job[]>([]),page=ref(1),total=ref(0),history=ref(false),busy=ref(false),error=ref('')
let timer:number|undefined,seq=0,disposed=false
async function refresh(next=page.value){
  if(disposed)return
  const id=++seq
  window.clearTimeout(timer)
  try{
    const data=await session.api<{items:Job[];total:number}>('/exports?page='+next+'&quarters='+history.value)
    if(id!==seq)return
    rows.value=data.items;total.value=data.total;page.value=next;error.value=''
    if(rows.value.some(j=>['QUEUED','RUNNING'].includes(j.status)))timer=window.setTimeout(()=>refresh(),2200)
  }catch(e){if(id===seq){rows.value=[];total.value=0;error.value=(e as Error).message}}
}
async function init(){
  try{
    const data=await session.api<NonNullable<typeof options.value>>('/dashboard/options')
    if(disposed)return
    options.value=data
    const today=options.value!.today
    dates.value=[today.slice(0,8)+'01',today]
    season.value=periods.value[0].start
    await refresh(1)
  }catch(e){error.value=(e as Error).message}
}
function switchTab(value:boolean){history.value=value;rows.value=[];void refresh(1)}
async function submit(retry?:Job){
  busy.value=true
  try{
    if(retry)await session.api('/exports/'+retry.id+'/retry',{})
    else{
      const quarter=periods.value.find(p=>p.start===season.value)
      if(quarterly.value){
        if(!port.value||!quarter)throw Error('请选择监管港和季度')
        await ElMessageBox.confirm('将按当前数据计算'+quarter.label+'的指标，已有版本会保留。','生成季度报表',{confirmButtonText:'生成新版本',cancelButtonText:'取消'})
      }else if(dates.value?.length!==2)throw Error('请选择起止日期')
      await session.api('/exports',{kind:kind.value,port:port.value||null,
        start:quarterly.value?quarter!.start:dates.value[0],end:quarterly.value?quarter!.end:dates.value[1]})
    }
    ElMessage.success('任务已提交')
    history.value=false
    await refresh(1)
  }catch(e){if(e instanceof Error)ElMessage.error(e.message)}
  finally{busy.value=false}
}
async function download(j:Job){
  try{
    const res=await fetch('/api/v1/exports/'+j.id+'/file',{cache:'no-store'})
    if(!res.ok)throw Error(res.status===403?'下载权限已变更，请重新查询':'下载失败，请检查登录状态')
    const url=URL.createObjectURL(await res.blob()),a=document.createElement('a')
    a.href=url;a.download=j.title+'-'+j.scope.filter.start+'-'+j.id+(j.revision?'-V'+j.revision+'.pdf':'.xlsx')
    a.click()
    window.setTimeout(()=>URL.revokeObjectURL(url),10000)
  }catch(e){ElMessage.error((e as Error).message);await refresh()}
}
onMounted(init)
onBeforeUnmount(()=>{disposed=true;seq++;window.clearTimeout(timer)})
</script>
<template>
  <main class="fleet reports">
    <div class="iam-title"><h2>台账与报表</h2><span>北京时间 · 仅限授权监管港</span></div>
    <section class="panel" v-if="options">
      <form class="filters" @submit.prevent="submit()">
        <ElSelect v-model="kind" aria-label="报表类型" style="width:166px">
          <ElOption v-for="c in choices.filter(c=>revise||c[0]!=='QUARTER')" :key="c[0]" :value="c[0]" :label="c[1]"/>
        </ElSelect>
        <ElSelect v-model="port" aria-label="监管港" style="width:180px" clearable value-on-clear="" :placeholder="quarterly?'请选择监管港':'全部授权港'">
          <ElOption v-for="p in options.ports" :key="p.id" :value="p.id" :label="p.name"/>
        </ElSelect>
        <ElSelect v-if="quarterly" v-model="season" aria-label="季度" style="width:205px">
          <ElOption v-for="p in periods" :key="p.start" :value="p.start" :label="p.label"/>
        </ElSelect>
        <ElDatePicker v-else v-model="dates" type="daterange" value-format="YYYY-MM-DD" range-separator="至"
          start-placeholder="起始日期" end-placeholder="截止日期" style="max-width:290px"/>
        <ElButton type="primary" native-type="submit" :loading="busy" :disabled="!options.ports.length">{{quarterly?'生成 / 重算 PDF':'导出 Excel'}}</ElButton>
      </form>
      <span>{{options.ports.length?choices.find(c=>c[0]===kind)?.[2]:'当前账号未分配监管港'}}</span>
    </section>
    <section class="panel">
      <div class="tabs">
        <button v-for="(name,i) in ['我的任务','季报历史']" :key="i" :aria-pressed="history===!!i" @click="switchTab(!!i)">{{name}}</button>
        <ElButton text :icon="Refresh" @click="options?refresh():init()">刷新</ElButton>
      </div>
      <p v-if="error" role="alert">{{error}}</p>
      <div v-else class="access-grid">
        <table class="iam-list">
          <thead><tr><th>报表 / 编号</th><th>监管港与统计区间</th><th>提交时间 / 模板</th><th>状态</th><th>操作</th></tr></thead>
          <tbody><tr v-for="j in rows" :key="j.id">
            <td><b>{{j.title}}</b> <b v-if="j.revision">V{{j.revision}}</b><small>#{{j.id}} · {{j.scope.filter.kind==='QUARTER'?'PDF':'XLSX'}}{{j.scope.automatic?' · 自动':''}}</small></td>
            <td>{{j.scope.area}}<small>{{j.scope.filter.start}} 至 {{j.scope.filter.end}}</small>
              <small v-if="j.scope.filter.type||j.scope.filter.operation">{{j.scope.filter.type||'全部船型'}} · {{j.scope.filter.operation||'全部作业方式'}}</small></td>
            <td>{{time(j.created)}}<small>{{j.template}}</small></td>
            <td><ElTag :type="j.status==='DONE'?'success':j.status==='FAILED'?'danger':'info'">{{states[j.status]}}</ElTag><small v-if="j.error">{{j.error}}</small></td>
            <td><ElButton v-if="j.status==='DONE'" link type="primary" :icon="Download" @click="download(j)">下载</ElButton>
              <ElButton v-else-if="j.status==='FAILED'&&(revise||j.scope.filter.kind!=='QUARTER')" link type="primary" :disabled="busy" @click="submit(j)">重试</ElButton>
              <span v-else>—</span></td>
          </tr></tbody>
        </table>
        <p v-if="!rows.length" class="empty">{{history?'暂无已生成的季度报表':'暂无导出任务，请选择台账类型和日期后导出'}}</p>
        <footer v-if="total" class="iam-pager">共 {{total}} 条
          <ElPagination background size="small" layout="prev,pager,next" :total="total" :current-page="page" :page-size="10" @update:current-page="refresh"/>
        </footer>
      </div>
    </section>
  </main>
</template>
<style scoped>
.panel{padding:18px 20px;margin-bottom:16px}
.iam-title>span,.panel>span,small,.empty{color:var(--fish-muted);font-size:13px}
.filters{margin-bottom:12px}
.tabs{display:flex;align-items:center;gap:24px;margin-bottom:14px}
.tabs button[aria-pressed]{font:inherit;font-weight:600;cursor:pointer;background:none;border:0;border-bottom:3px solid transparent;padding:9px 2px;color:var(--fish-muted)}
.tabs button[aria-pressed=true]{color:var(--fish-action);border-color:currentColor}
.tabs .el-button{margin-left:auto}
small{display:block;margin-top:5px}
td{max-width:320px;overflow-wrap:anywhere;white-space:normal}
.empty{text-align:center;padding:48px 0}
</style>

<script setup lang="ts">
import {ref,computed,onMounted} from 'vue'
import {useRoute} from 'vue-router'
import {ElButton,ElDatePicker,ElDrawer,ElDialog,ElInput,ElMessage,ElOption,ElSelect,ElTag} from 'element-plus'
import {Refresh,Search,Plus} from '@element-plus/icons-vue'
import {useSession} from '../session'
import Pager from '../system/Pager.vue'
import {usePage} from '../system/access'
import {labels,tone} from '../compliance/types'
import {states,actions,local,time,type Options,type Detail,type Row} from './types'
import Editor from './Editor.vue'
import Review from './Review.vue'
const auth=useSession(),route=useRoute(),url='/voyages'
const options=ref<Options>(),keyword=ref(String(route.query.keyword||'')),state=ref(''),port=ref<number>(),range=ref<string[]>()
const {rows,total,loading,error,page,size,load,resize,search}=usePage<Row>(url)
const detail=ref<Detail>(),editing=ref(false),opening=ref(false),failure=ref(''),op=ref(''),busy=ref(false)
const reason=ref(''),actual=ref(''),actualPort=ref<number>(),issue=ref('')
const trip=computed(()=>detail.value?.trip)
const required=computed(()=>['REQUEST_REVIEW','RECHECK','RETURN','WITHDRAW','CANCEL','REJECT_ARRIVAL'].includes(op.value)||
  op.value==='CLOSE'&&!!detail.value?.arrival?.exceptions.length)
const hint:Record<string,string>={SUBMIT:'将以当前资料重新核验，保存本次报备修订。',APPROVE:'重新核验通过后进入待出港，仍需单独确认出港。',
  DEPART:'按实际出港时间重新核验，成功后冻结出航名单。',REQUEST_REVIEW:'监管员核实资料后重新计算，复核不能直接放行。',
  RECHECK:'复核只更正资料或规则适用性，复算允许后进入待审批。',CLOSE:'核销后航次将结束，未结告警和整改任务继续保留。',
  CANCEL:'取消后无法恢复，船舶可重新报备。',REJECT_ARRIVAL:'退回后恢复在海状态，历史申报保留。'}
const query=()=>search({keyword:keyword.value.trim(),state:state.value,port:String(port.value||''),start:range.value?.[0]||'',end:range.value?.[1]||''})
function reset(){keyword.value=state.value='';port.value=range.value=undefined;query()}
async function init(){
  try{options.value=await auth.api<Options>(url+'/options');await query()}
  catch(e){error.value=(e as Error).message}
}
async function inspect(id:string|number){
  if(opening.value)return
  opening.value=true;failure.value=''
  try{detail.value=await auth.api<Detail>(url+'/'+id)}
  catch(e){detail.value=undefined;ElMessage.error((e as Error).message)}
  finally{opening.value=false}
}
async function saved(id:string){
  editing.value=false;ElMessage.success('报备计划已保存')
  await Promise.all([inspect(id),load()])
}
let last='',key=''
function choose(action:string){
  if(action==='EDIT'){editing.value=true;return}
  op.value=action;issue.value=reason.value='';actual.value=local();actualPort.value=trip.value?.plan.returnPort
  last=''
  if(action==='PRECHECK')execute()
}
async function execute(){
  if(busy.value||!trip.value)return
  const t=trip.value,action=op.value
  if(required.value&&!reason.value.trim()){issue.value='请填写原因或核销说明';return}
  const body=action==='SUBMIT'?{version:t.version,remark:reason.value}:
    {action,version:t.version,reason:reason.value,actualTime:['ARRIVE','DEPART'].includes(action)?actual.value+'+08:00':undefined,
      actualPort:action==='ARRIVE'?actualPort.value:undefined}
  if(last!==JSON.stringify(body)){last=JSON.stringify(body);key=crypto.randomUUID()}
  busy.value=true;issue.value=failure.value=''
  try{
    const result=await auth.api<{state:string;audit?:{decision:string}}>(url+'/'+t.id+(action==='SUBMIT'?'/submit':'/actions'),body,key)
    op.value=''
    const message=actions[action]+' · '+states[result.state]+(result.audit?' · '+labels[result.audit.decision]:'')
    if(result.state==='CORRECTION')ElMessage.warning(message)
    else ElMessage.success(message)
    await Promise.all([inspect(t.id),load()])
    auth.summary().catch(()=>{})
  }catch(e){
    if(action==='PRECHECK'){failure.value=(e as Error).message;op.value=''}
    else issue.value=(e as Error).message
  }finally{busy.value=false}
}
onMounted(async()=>{await init();if(options.value&&/^\d+$/.test(String(route.query.id)))await inspect(String(route.query.id))})
</script>

<template>
<main class="fleet">
  <div class="iam-title"><h2>出海报备</h2>
    <div><ElButton :icon="Refresh" :loading="loading" @click="init">刷新</ElButton>
      <ElButton v-if="auth.user?.permissions.includes('voyage:apply')" type="primary" :icon="Plus" :disabled="!options" @click="editing=true">新建航次</ElButton></div>
  </div>
  <section class="panel">
    <form class="filters" @submit.prevent="query">
      <ElInput v-model="keyword" clearable :prefix-icon="Search" placeholder="船号、船名或航次号" style="width:220px"/>
      <ElSelect v-model="port" clearable placeholder="立项监管港" style="width:145px"><ElOption v-for="p in options?.ports" :key="p.id" :value="p.id" :label="p.name"/></ElSelect>
      <ElSelect v-model="state" clearable placeholder="全部状态" style="width:130px"><ElOption v-for="(s,k) in states" :key="k" :label="s" :value="k" :disabled="k==='NEW'" v-show="k!=='NEW'"/></ElSelect>
      <ElDatePicker v-model="range" type="daterange" value-format="YYYY-MM-DD" start-placeholder="计划出港起" end-placeholder="计划出港止" style="max-width:270px"/>
      <ElButton type="primary" native-type="submit">查询</ElButton><ElButton @click="reset">重置</ElButton>
    </form>
    <p v-if="loading">正在读取航次…</p><p v-else-if="error" role="alert">{{error}}</p>
    <div v-else class="access-grid">
      <table class="iam-list">
        <thead><tr><th>船舶 / 航次号</th><th>监管港 / 申请人</th><th>计划出港 / 返港</th><th>最近核验</th><th>航次状态</th><th>操作</th></tr></thead>
        <tbody><tr v-for="r in rows" :key="r.id">
          <td><b>{{r.boat}}</b><small>{{r.number}}</small></td><td>{{r.port}}<small>{{r.applicant}}</small></td>
          <td>{{time(r.start)}}<small>{{time(r.end)}}</small></td>
          <td><ElTag v-if="r.decision" :type="tone(r.decision)">{{labels[r.decision]}}</ElTag><span v-else>未核验</span></td>
          <td><b>{{states[r.state]}}</b><small>{{r.status==='REVIEW'?'已申请复核':r.revision?'第 '+r.revision+' 次申报':'尚未提交'}}</small></td>
          <td><ElButton link type="primary" :disabled="opening" @click="inspect(r.id)">{{['CLOSED','CANCELLED'].includes(r.state)?'查看记录':'查看办理'}}</ElButton></td>
        </tr><tr v-if="!rows.length"><td colspan="6" class="empty">暂无匹配航次</td></tr></tbody>
      </table>
    </div>
    <Pager :page="page" :total="total" :size="size" :loading="loading" @page="load" @resize="resize"/>
  </section>
  <ElDrawer v-if="detail&&trip&&options" :model-value="true" :title="detail.boat+'　'+trip.number" size="min(1080px,92vw)"
    :before-close="done=>{if(!busy&&!opening)done()}" @closed="detail=undefined">
    <Review :key="trip.id+'-'+trip.version" :detail="detail" :options="options"/>
    <template #footer>
      <p role="alert" v-if="failure">{{failure}}</p>
      <ElButton :loading="opening" :disabled="busy" @click="inspect(trip.id)">刷新详情</ElButton>
      <ElButton v-for="a in detail.actions" :key="a" :disabled="busy||opening"
        :type="['CANCEL','RETURN','REJECT_ARRIVAL','WITHDRAW'].includes(a)?'danger':a==='EDIT'||a==='PRECHECK'?'default':'primary'"
        :plain="['CANCEL','RETURN','REJECT_ARRIVAL','WITHDRAW'].includes(a)" @click="choose(a)">{{actions[a]}}</ElButton>
    </template>
  </ElDrawer>
  <Editor v-if="editing&&options" :options="options" :detail="detail" @saved="saved" @close="editing=false"/>
  <ElDialog :model-value="!!op&&op!=='PRECHECK'" :title="actions[op]+' · '+trip?.number" width="510px" :close-on-click-modal="false"
    :before-close="done=>{if(!busy){op='';done()}}">
    <p v-if="hint[op]">{{hint[op]}}</p>
    <p v-if="op==='CLOSE'&&detail?.arrival?.exceptions.length" role="alert">{{detail.arrival.exceptions.join('；')}}</p>
    <label v-if="op==='ARRIVE'">实际回港<ElSelect v-model="actualPort"><ElOption v-for="p in options?.ports" :key="p.id" :label="p.name" :value="p.id"/></ElSelect></label>
    <label v-if="['DEPART','ARRIVE'].includes(op)">实际{{op==='DEPART'?'出港':'回港'}}时间（北京时间）
      <ElDatePicker v-model="actual" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" :clearable="false"/></label>
    <label>{{op==='SUBMIT'?'修订说明':'办理说明'}}{{required?'（必填）':'（选填）'}}<ElInput v-model="reason" type="textarea" maxlength="160" show-word-limit :rows="3"/></label>
    <p v-if="issue" role="alert">{{issue}}</p>
    <template #footer><ElButton :disabled="busy" @click="op=''">返回</ElButton>
      <ElButton type="primary" :loading="busy" @click="execute">{{op==='DEPART'?'确认出港':'确认'+actions[op]}}</ElButton></template>
  </ElDialog>
</main>
</template>
<style scoped>
small{display:block;margin-top:5px;color:#506780;font-size:13px}
label{display:grid;gap:8px;margin:16px 0}
.empty{text-align:center;padding:50px}
[role=alert]{color:#ab2932}
</style>

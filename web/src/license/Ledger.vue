<script setup lang="ts">
import {computed,onMounted,ref} from 'vue'
import {useRoute} from 'vue-router'
import {ElButton,ElInput,ElSelect,ElOption,ElDrawer,ElDatePicker,ElTag,ElMessage,ElInputNumber,ElCheckbox} from 'element-plus'
import {Refresh,Search} from '@element-plus/icons-vue'
import Pager from '../system/Pager.vue'
import {usePage,time} from '../system/access'
import {useSession} from '../session'
import {download} from '../fleet/types'
import type {Scope} from '../crew/types'

interface Subject{type:string;id:string;name:string;port:string;code:string}
interface Options{subjects:Subject[];kinds:{code:string;name:string;enabled:boolean}[];operations:string[];grades:string[];duties:string[]}
interface Doc{id:string;serial:string;issuer:string;revision:number;start:string;end:string;verified:string|null;scope:Scope|null;status:string}
interface Row{subject:Subject;kind:string;doc:Doc|null;level:string;days:number|null;latest:number;threshold:number}
const auth=useSession(),route=useRoute()
const can=(op:string)=>auth.user?.permissions.includes('license:'+op)
const path='/certificates'
const options=ref<Options>(),today=ref(''),keyword=ref(''),subject=ref(''),kind=ref(''),level=ref(''),history=ref(false)
const focus=ref(String(route.query.focus||'')),range=ref<string[]|null>(null)
const levels=['过期','紧急','临期','正常','缺证','未核验','未生效','已撤销','已归档']
const {rows,page,size,total,loading,error,load,search,resize}=usePage<Row,{today:string}>(path,d=>today.value=d.today)
const row=ref<Row>(),open=ref(false),busy=ref(false),issue=ref(''),mode=ref('view'),reason=ref(''),file=ref<File>()
const label=(k:string)=>options.value?.kinds.find(x=>x.code===k)?.name||k
const key=(s:Subject)=>s.type+s.id
const name=(s:Subject)=>s.name+' · '+s.port+(s.type==='C'?' #'+s.id:'')
const recent=computed(()=>row.value?.doc?.revision===row.value?.latest)
const title=computed(()=>({view:'证照详情',add:row.value?.latest?'换证登记':'录入证照',verify:'核验证照',revoke:'撤销证照'} as Record<string,string>)[mode.value])
const blank=()=>({serial:'',issuer:'',start:'',end:'',duty:'',grade:'',tonnage:undefined as number|undefined,power:undefined as number|undefined,operations:[] as string[]})
const form=ref(blank())
function query(){
  focus.value=''
  return search({keyword:keyword.value.trim(),subject:subject.value,kind:kind.value,level:level.value,
    start:range.value?.[0]||'',end:range.value?.[1]||'',history:String(history.value)})
}
function reset(target=''){
  keyword.value=kind.value=subject.value='';level.value=target;history.value=false;range.value=null
  return query()
}
function show(r:Row,action='view'){
  row.value=r;mode.value=action;issue.value=reason.value='';file.value=undefined
  form.value={...blank(),...r.doc?.scope,issuer:r.doc?.issuer||''}
  open.value=true
}
function versions(r:Row){
  open.value=false;subject.value=key(r.subject);kind.value=r.kind;keyword.value=level.value='';range.value=null;history.value=true
  query()
}
function select(e:Event){file.value=(e.target as HTMLInputElement).files?.[0]}
async function proof(){
  const f=file.value
  if(!f||!f.size||f.size>3145728)throw Error('请上传非空且不超过 3 MB 的凭证')
  const content=await new Promise<string>((resolve,reject)=>{
    const reader=new FileReader()
    reader.onload=()=>resolve(String(reader.result).split(',')[1])
    reader.onerror=()=>reject(Error('凭证读取失败'))
    reader.readAsDataURL(f)
  })
  return {name:f.name,content}
}
async function original(){
  try{
    const data=await auth.api<{name:string;content:string}>(path+'/'+row.value?.doc?.id+'/file',{})
    download(data.name,new Blob([Uint8Array.from(atob(data.content),x=>x.charCodeAt(0))]))
  }catch(e){ElMessage.error((e as Error).message)}
}
async function submit(){
  const r=row.value
  if(!r||busy.value)return
  busy.value=true;issue.value=''
  try{
    if(mode.value==='add'){
      const f=form.value
      if(!f.serial.trim()||!f.issuer.trim()||!f.start||!f.end||f.start>f.end)throw Error('请检查编号、签发机构及有效期')
      await auth.api(path,{type:r.subject.type,subject:r.subject.id,kind:r.kind,latest:r.latest,serial:f.serial,issuer:f.issuer,
        start:f.start,end:f.end,proof:await proof(),scope:r.kind==='COMPETENCY'?{duty:f.duty,grade:f.grade,tonnage:f.tonnage,power:f.power,operations:f.operations}:null})
    }else{
      if(!reason.value.trim())throw Error('请填写操作原因')
      await auth.api(path+'/'+r.doc?.id+'/'+mode.value,{reason:reason.value})
    }
    ElMessage.success(title.value+'成功')
    open.value=false
    if(mode.value==='add')versions(r)
    else await load()
    auth.summary().catch(()=>{})
  }catch(e){issue.value=(e as Error).message}
  finally{busy.value=false}
}
async function init(){
  try{
    options.value=await auth.api<Options>(path+'/options')
    if(focus.value){
      await search({focus:focus.value})
      if(rows.value.length)show(rows.value[0])
    }else{
      subject.value=String(route.query.subject||'')
      kind.value=String(route.query.kind||'')
      await query()
    }
  }catch(e){error.value=(e as Error).message}
}
onMounted(init)
</script>
<template>
<main class="fleet">
  <div class="iam-title"><h2>证照台账</h2><ElButton :icon="Refresh" :loading="loading" @click="init">刷新</ElButton></div>
  <section class="panel">
    <form class="filters" @submit.prevent="query">
      <ElInput v-model="keyword" :prefix-icon="Search" clearable placeholder="姓名、船名、船号或证照编号" style="width:245px"/>
      <ElSelect v-model="subject" filterable clearable placeholder="全部船舶与船员" style="width:235px">
        <ElOption v-for="s in options?.subjects" :key="key(s)" :label="name(s)" :value="key(s)"/>
      </ElSelect>
      <ElSelect v-model="kind" clearable placeholder="全部证照类型">
        <ElOption v-for="k in options?.kinds" :key="k.code" :label="k.name" :value="k.code"/>
      </ElSelect>
      <ElSelect v-model="level" clearable placeholder="全部状态" style="width:130px">
        <ElOption v-for="l in levels" :key="l" :value="l"/>
      </ElSelect>
      <ElCheckbox v-model="history">包含归档版本</ElCheckbox>
      <div class="dates"><ElDatePicker type="daterange" v-model="range" value-format="YYYY-MM-DD" start-placeholder="到期日起" end-placeholder="到期日止" range-separator="至"/>
        <ElButton type="primary" native-type="submit" :loading="loading">查询</ElButton>
        <ElButton @click="reset()">重置</ElButton>
        <ElButton v-if="can('write')" @click="reset('缺证')">查看缺证项</ElButton>
      </div>
    </form>
    <p class="hint" v-if="focus">已定位到提醒对应版本。<ElButton link type="primary" @click="reset()">返回完整台账</ElButton></p>
    <p v-else class="hint">按北京时间 {{today}} 计算。到期当天至 7 天为紧急，临期阈值按港口配置。{{can('write')?'从缺证行录入，已有证照可换证。':''}}</p>
    <p v-if="error" role="alert">{{error}}</p>
    <div v-else class="access-grid">
      <table class="iam-list"><thead><tr><th>船舶 / 船员</th><th>证照类型</th><th>编号 / 版本</th><th>有效期</th><th>状态</th><th>操作</th></tr></thead>
        <tbody><tr v-for="r in rows" :key="key(r.subject)+r.kind+r.doc?.id">
          <td><b>{{r.subject.name}}</b><br><small>{{r.subject.type==='V'?'渔船':'船员 #'+r.subject.id}} · {{r.subject.port}}</small></td>
          <td>{{label(r.kind)}}</td>
          <td>{{r.doc?.serial||'—'}}<br v-if="r.doc"><small v-if="r.doc">V{{r.doc.revision}}</small></td>
          <td><template v-if="r.doc">{{r.doc.start}}<br>至 {{r.doc.end}}</template><span v-else>—</span></td>
          <td><ElTag :type="r.level==='正常'?'success':r.level==='过期'||r.level==='紧急'?'danger':r.level==='临期'?'warning':'info'">{{r.level}}</ElTag>
            <small v-if="r.days!==null&&levels.slice(0,4).includes(r.level)" class="days">{{r.days===0?'今日到期':r.days<0?'已过期 '+(-r.days)+' 天':'剩余 '+r.days+' 天'}}</small></td>
          <td><ElButton v-if="r.doc" link type="primary" @click="show(r)">详情</ElButton>
            <ElButton v-if="can('write')&&(!r.doc||r.doc.revision===r.latest&&r.level!=='未核验')" link type="primary" @click="show(r,'add')">{{r.doc?'换证':'录入'}}</ElButton>
            <ElButton v-if="can('verify')&&r.level==='未核验'" link type="primary" @click="show(r,'verify')">核验</ElButton>
            <span v-if="!r.doc&&!can('write')">—</span>
          </td>
        </tr></tbody>
      </table>
      <p v-if="!rows.length" class="empty">{{loading?'加载中…':'暂无符合条件的证照记录'}}</p>
      <Pager :total="total" :page="page" :size="size" :loading="loading" @page="load" @resize="resize"/>
    </div>
  </section>
  <ElDrawer v-model="open" :title="title" size="545px" destroy-on-close :close-on-click-modal="false" :show-close="!busy" :close-on-press-escape="!busy">
    <template v-if="row">
      <h3>{{row.subject.name}} · {{label(row.kind)}}</h3>
      <p class="hint">{{row.subject.port}}　{{mode==='add'?'新版本 V'+(row.latest+1):'V'+row.doc?.revision+' · '+row.level}}</p>
      <template v-if="mode==='add'">
        <div class="pair">
          <label>证照编号<ElInput v-model="form.serial" maxlength="80" placeholder="请输入证照编号"/></label>
          <label>签发机构<ElInput v-model="form.issuer" maxlength="120" placeholder="请输入签发机构"/></label>
          <label>生效日<ElDatePicker v-model="form.start" placeholder="生效日期" value-format="YYYY-MM-DD"/></label>
          <label>到期日<ElDatePicker v-model="form.end" placeholder="到期日期" value-format="YYYY-MM-DD"/></label>
          <template v-if="row.kind==='COMPETENCY'">
            <label>适任职务<ElSelect v-model="form.duty"><ElOption v-for="s in options?.duties" :key="s" :value="s"/></ElSelect></label>
            <label>适任等级<ElSelect v-model="form.grade"><ElOption v-for="s in options?.grades" :key="s" :value="s"/></ElSelect></label>
            <label>总吨位上限<ElInputNumber v-model="form.tonnage" :min="0" :precision="2" :controls="false"/></label>
            <label>主机功率上限（千瓦）<ElInputNumber v-model="form.power" :min="0" :precision="2" :controls="false"/></label>
          </template>
        </div>
        <label class="field" v-if="row.kind==='COMPETENCY'">允许作业方式<ElSelect v-model="form.operations" multiple>
          <ElOption v-for="op in options?.operations" :key="op" :value="op"/></ElSelect></label>
        <label class="field">原件（不超过 3 MB）<input type="file" @change="select"></label>
        <p class="hint">提交后等待核验。新版核验通过并生效后，旧版自动归档。</p>
      </template>
      <template v-else-if="row.doc">
        <dl>
          <dt>证照编号</dt><dd>{{row.doc.serial}}</dd><dt>签发机构</dt><dd>{{row.doc.issuer}}</dd>
          <dt>有效期</dt><dd>{{row.doc.start}} 至 {{row.doc.end}}</dd>
          <dt>核验时间</dt><dd>{{time(row.doc.verified)}}</dd>
          <dt>临期阈值</dt><dd>{{row.threshold}} 天</dd>
          <template v-if="row.doc.scope"><dt>适任范围</dt><dd>{{row.doc.scope.duty}} · {{row.doc.scope.grade}}<br>总吨位 ≤ {{row.doc.scope.tonnage}}，功率 ≤ {{row.doc.scope.power}} 千瓦<br>{{row.doc.scope.operations?.join('、')}}</dd></template>
        </dl>
        <ElButton v-if="can('file')" @click="original">下载原件</ElButton>
        <ElButton v-if="mode==='view'" @click="versions(row)">查看全部版本</ElButton>
        <label v-if="mode!=='view'" class="field">{{mode==='verify'?'核验说明':'撤销原因'}}
          <ElInput type="textarea" :rows="3" v-model="reason" maxlength="160" placeholder="请填写操作依据"/>
        </label>
        <p class="hint" v-if="mode==='revoke'">撤销后该版本不能再作为有效证据，已归档版本不会恢复。</p>
      </template>
    </template>
    <template #footer>
      <p v-if="issue" role="alert" class="field-error">{{issue}}</p>
      <template v-if="row&&mode==='view'">
        <ElButton v-if="can('verify')&&!['已归档','已撤销'].includes(row.level)" type="danger" plain @click="show(row,'revoke')">撤销证照</ElButton>
        <ElButton v-if="can('verify')&&row.level==='未核验'" type="primary" @click="show(row,'verify')">核验</ElButton>
        <ElButton v-if="can('write')&&recent&&row.level!=='未核验'" type="primary" @click="show(row,'add')">换证</ElButton>
      </template>
      <template v-else>
        <ElButton @click="open=false" :disabled="busy">取消</ElButton>
        <ElButton :type="mode==='revoke'?'danger':'primary'" :loading="busy" @click="submit">{{mode==='add'?'提交待核验':mode==='verify'?'确认核验通过':'确认撤销'}}</ElButton>
      </template>
    </template>
  </ElDrawer>
</main>
</template>
<style scoped>
.dates{display:flex;gap:12px;align-items:center;width:100%}
.dates :deep(.el-date-editor){flex:none;width:310px}
.hint,small,.empty{color:var(--fish-muted);font-size:13px}
.hint{line-height:1.8;margin:10px 0 16px}
.days{display:block;margin-top:4px}
.empty{text-align:center;margin:44px}
.pair{display:grid;grid-template-columns:1fr 1fr;gap:16px}
.pair label{min-width:0;display:grid;gap:8px}
.pair :deep(.el-input-number),.pair :deep(.el-date-editor){width:100%}
td:first-child,td:nth-child(3){max-width:220px;overflow-wrap:anywhere}
dd{overflow-wrap:anywhere}
</style>

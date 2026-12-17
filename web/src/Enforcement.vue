<script setup lang="ts">
import {computed,onMounted,ref} from 'vue'
import {useRoute} from 'vue-router'
import {ElButton,ElDialog,ElDrawer,ElInput,ElMessage,ElTag} from 'element-plus'
import {useSession} from './session'
interface Boat{id:number;number:string;name:string;port:number;type:string;owner:number;ownerName:string;managed:boolean;mine:boolean}
interface Log{id:number;violation_id:number;vessel_id:number;delta:number;period_year:number;reason:string;created_at:string;kind:string;happened_at:string;status:string;alert_id:number}
interface Task{id:number;vessel_id:number;violation_id:number;assignee_id:number;requirement:string;deadline:string;status:string;version:number;display_name:string;closed_at:string}
interface Step{id:number;action:string;detail:string;display_name:string;created_at:string;completed_at:string;file_id:number;file_name:string}
interface Alert{id:number;vessel_id:number;voyage_id:number;voyage_no:string;kind:string;status:string;handler_id:number;finding:string;first_at:string;last_at:string;occurrences:number;violation_id:number}
interface Kind{id:number;name:string;points:number;vessel_type:string;port_id:number;port_name:string;valid_from:string;valid_to:string}
interface Basis{id:number;title:string;revision:number;clause:string;valid_from:string;valid_to:string}
interface Board{ports:{id:number;name:string}[];boats:Boat[];tasks:Task[];alerts:Alert[];logs:Log[];kinds:Kind[];basis:Basis[];now:string}
interface Case{id:number;kind:string;vessel_id:number;display_name:string;status:string;happened_at:string;facts:string;alert_id:number;voyage_no:string;snapshot:string;logs:Log[];file_name:string;file_id:number}
const auth=useSession(),route=useRoute(),base='/enforcement',can=(op:string)=>auth.user?.permissions.includes('enforcement:'+op)
const manage=can('manage'),tracking=manage&&auth.user?.permissions.includes('tracking:manage')&&auth.user.permissions.includes('tracking:read')
const tab=ref('记分流水'),data=ref<Board>(),loading=ref(false),busy=ref(false),error=ref(''),issue=ref('')
const vessel=ref(0),year=ref(new Date().getFullYear()),status=ref(''),kind=ref(''),from=ref(''),to=ref('')
const states:Record<string,string>={PENDING:'待整改',WORKING:'整改中',REVIEW:'待复查',CLOSED:'已销号'}
const labels:Record<string,string>={OPEN:'待认领',CLAIMED:'核实中',CONFIRMED:'已确认',DISMISSED:'误报关闭',CLOSED:'已登记违规',BAN:'进入禁区',BOUNDARY:'作业区越界',OFFLINE:'船位失联',DISTANCE:'离岸超距'}
const names:Record<string,string>={ISSUE:'下发整改',ACCEPT:'确认整改',SAVE:'保存草稿',SUBMIT:'提交复查',RETURN:'退回整改',CLOSE:'复查销号',REVERSE:'撤销违规',REGISTER:'登记违规',PUBLISH:'新增类型',END:'设置失效日期',CLAIM:'认领告警',CONFIRM:'确认告警',DISMISS:'关闭误报'}
const time=(s:string)=>s?.slice(0,19).replace('T',' ')||'—'
const boat=(id:number)=>data.value?.boats.find(b=>b.id===id)
const ships=computed(()=>data.value?.boats.filter(b=>b.managed&&!b.mine)||[])
const filtered=(id:number)=>!vessel.value||id===vessel.value
const logs=computed(()=>data.value?.logs.filter(l=>l.period_year===year.value&&filtered(l.vessel_id))||[])
const totals=computed(()=>data.value?.boats.filter(b=>filtered(b.id)).map(b=>({b,total:logs.value.filter(l=>l.vessel_id===b.id).reduce((n,l)=>n+l.delta,0)})).filter(r=>vessel.value||logs.value.some(l=>l.vessel_id===r.b.id))||[])
const alerts=computed(()=>data.value?.alerts.filter(a=>filtered(a.vessel_id)&&(!status.value||status.value===a.status)&&(!kind.value||kind.value===a.kind)
 &&(!from.value||a.first_at>=from.value)&&(!to.value||a.first_at<to.value))||[])
const tasks=(s:string)=>data.value?.tasks.filter(t=>filtered(t.vessel_id)&&t.status===s)||[]
const late=(t:Task)=>!t.closed_at&&t.deadline<(data.value?.now||'')
const selected=ref<Case>(),task=ref<Task>(),steps=ref<Step[]>([]),alert=ref<Alert>(),drawer=ref(''),op=ref('')
const drawerVisible=computed({get:()=>!!drawer.value,set:(show:boolean)=>{if(!show)drawer.value=''}})
const prompts:Record<string,string>={REGISTER:'事实说明',REVERSE:'撤销原因',ISSUE:'整改要求',SAVE:'整改措施',SUBMIT:'整改措施',RETURN:'退回理由',CLOSE:'复查意见',CONFIRM:'核实结论',DISMISS:'误报原因'}
const description=computed(()=>prompts[op.value])
const trace=ref<{points:{id:number;lon:number;lat:number;sampled_at:string}[];alerts:{id:number;evidence:{first?:{id:number};details:Record<string,unknown>}}[]}>()
const evidence=computed(()=>trace.value?.alerts.find(a=>a.id===alert.value?.id)?.evidence)
const segment=computed(()=>{
 const points=trace.value?.points||[],i=points.findIndex(p=>p.id===evidence.value?.first?.id)
 return i<0?[]:points.slice(Math.max(0,i-2),i+3)
})
const snapshot=computed(()=>selected.value?JSON.parse(selected.value.snapshot):null)
const blank=()=>({port:data.value?.ports[0]?.id||0,vessel:0,kind:0,basis:0,at:'',detail:'',deadline:'',hazard:'',name:'',type:'*',points:3,start:'',end:'',draft:0})
const form=ref(blank()),file=ref<File>(),source=ref<Alert>(),linked=ref(0),ending=ref(0)
const ship=computed(()=>boat(form.value.vessel))
const applicable=(x:Kind|Basis)=>x.valid_from<=form.value.at.slice(0,10)&&(!x.valid_to||x.valid_to>form.value.at.slice(0,10))
const choices=computed(()=>data.value?.kinds.filter(k=>k.port_id===ship.value?.port&&(k.vessel_type==='*'||k.vessel_type===ship.value.type)&&applicable(k))||[])
const draft=computed(()=>steps.value.at(-1)?.action==='SAVE'?steps.value.at(-1):undefined)
let seq=0
async function load(){
 loading.value=true;error.value=''
 try{data.value=await auth.api<Board>(base)}
 catch(e){data.value=undefined;drawer.value='';error.value=(e as Error).message}
 finally{loading.value=false}
}
async function inspect(mode:string,id:number){
 const token=++seq
 issue.value='';drawer.value=mode;task.value=undefined;steps.value=[];selected.value=undefined;alert.value=undefined;trace.value=undefined
 try{
  if(mode==='违规详情'){
   const v=await auth.api<Case>(base+'/violations/'+id)
   if(seq===token)selected.value=v
  }else if(mode==='整改详情'){
   const t=data.value?.tasks.find(t=>t.id===id)
   if(!t)throw Error('无权查看该任务')
   const history=await auth.api<Step[]>(base+'/tasks/'+id)
   if(seq===token){task.value=t;steps.value=history}
  }else{
   const a=data.value?.alerts.find(a=>a.id===id)
   if(!a)throw Error('告警不可见')
   const track=await auth.api<NonNullable<typeof trace.value>>('/tracking/'+a.voyage_id)
   if(seq===token){alert.value=a;trace.value=track}
  }
 }catch(e){if(seq===token)issue.value=(e as Error).message}
}
function open(action:string,a?:Alert,violation?:Case){
 issue.value='';op.value=action;source.value=a;linked.value=violation?.id||0;file.value=undefined
 const v=violation?.vessel_id||a?.vessel_id||ships.value.find(b=>b.id===vessel.value)?.id||ships.value[0]?.id||0
 form.value={...blank(),vessel:v,at:(a?.first_at||data.value?.now||'').slice(0,19),detail:action==='REGISTER'?a?.finding||'':''}
 if(['SAVE','SUBMIT'].includes(action)){
   const d=draft.value
   form.value.at=d?.completed_at||''
   form.value.detail=d?.detail||''
   form.value.draft=d?.file_id?d.id:0
 }
}
async function proof(){
 const f=file.value
 if(!f)return undefined
 if(!f.size||f.size>3145728)throw Error('请选择非空且不超过 3 MB 的文件')
 return {name:f.name,content:await new Promise<string>((resolve,reject)=>{
   const reader=new FileReader()
   reader.onload=()=>resolve(String(reader.result).split(',')[1]);reader.onerror=()=>reject(Error('读取失败'));reader.readAsDataURL(f)
 })}
}
async function download(id:number,name:string){
 try{const bytes=await auth.api<string>(base+'/files/'+id)
 const a=document.createElement('a');a.href='data:application/octet-stream;base64,'+bytes;a.download=name;a.click()
 }catch(e){ElMessage.error((e as Error).message)}
}
async function save(){
 if(busy.value)return
 busy.value=true;issue.value=''
 const f=form.value,action=op.value
 let mode='',id=0
 try{
  if(action==='REGISTER'){
   if(!choices.value.some(k=>k.id===f.kind)||!f.basis||!file.value)throw Error('请核对类型、依据并上传证据')
   const path=source.value?'/alerts/'+source.value.id+'/violations':base+'/violations'
   id=(await auth.api<{id:number}>(path,{vessel:f.vessel,kind:f.kind,basis:f.basis,happened:f.at,facts:f.detail,proof:await proof()})).id
   mode='违规详情';tab.value='记分流水';year.value=Number(f.at.slice(0,4));vessel.value=f.vessel
  }else if(action==='REVERSE'){
   id=selected.value!.id;mode='违规详情'
   await auth.api(base+'/violations/'+id+'/reverse',{reason:f.detail})
  }else if(action==='ISSUE'){
   id=await auth.api<number>(base+'/tasks',{vessel:f.vessel,violation:linked.value||null,assignee:ship.value?.owner,hazard:f.hazard,requirement:f.detail,deadline:f.deadline})
   mode='整改详情';tab.value='整改看板';vessel.value=f.vessel
  }else if(action==='PUBLISH'){
   await auth.api(base+'/kinds',{port:f.port,name:f.name,type:f.type,points:f.points,start:f.start,end:f.end||null})
  }else if(action==='END'){
   await auth.api(base+'/kinds/'+ending.value+'/end',{end:f.end})
  }else if(['CLAIM','CONFIRM','DISMISS'].includes(action)){
   id=alert.value!.id;mode='告警详情'
   await auth.api('/tracking/'+alert.value!.voyage_id+'/alerts/'+id,{action,reason:f.detail})
  }else{
   id=task.value!.id;mode='整改详情'
   await auth.api(base+'/tasks/'+id,{version:task.value!.version,action,detail:f.detail,completed:f.at||null,proof:await proof(),draft:f.draft||null})
  }
  op.value='';await load()
  if(mode&&data.value)await inspect(mode,id)
  ElMessage.success(names[action]+'成功')
 }catch(e){issue.value=(e as Error).message}finally{busy.value=false}
}
onMounted(async()=>{
 await load()
 if(!data.value)return
 year.value=Number(data.value.now.slice(0,4))
 const q=route.query
 if(q.tab==='tasks')tab.value='整改看板'
 if(q.vessel)vessel.value=Number(q.vessel)
 if(q.task){tab.value='整改看板';await inspect('整改详情',Number(q.task))}
 else if(q.violation)await inspect('违规详情',Number(q.violation))
 else if(q.alert){
   const a=data.value.alerts.find(a=>a.id===Number(q.alert))
   if(a?.violation_id)await inspect('违规详情',a.violation_id)
   else if(a?.status==='CONFIRMED')open('REGISTER',a)
   else await inspect('告警详情',Number(q.alert))
 }
})
</script>

<template>
<main class="enforce">
 <div class="line"><h2>违规与整改</h2><ElTag type="warning">教学模拟</ElTag><span class="grow">北京时间 {{time(data?.now||'')}}</span>
 <ElButton :loading="loading" @click="load">刷新</ElButton>
 <template v-if="manage&&(ships.length||tab==='类型配置')">
  <ElButton v-if="tab==='类型配置'" type="primary" @click="open('PUBLISH')">新增类型</ElButton>
  <ElButton v-else-if="tab==='整改看板'" type="primary" @click="open('ISSUE')">下发整改</ElButton>
  <ElButton v-else type="primary" @click="open('REGISTER')">手工登记</ElButton>
 </template></div>
 <p role="alert" v-if="error">{{error}}</p>
 <section v-if="data" class="panel">
 <div class="tabs"><button v-for="s in ['记分流水','整改看板',...(tracking?['告警中心']:[]),...(manage?['类型配置']:[])]" :key="s" :class="{active:s===tab}" @click="tab=s">{{s}}</button></div>
 <div class="line" v-if="tab!=='类型配置'">
 <select aria-label="选择渔船" v-model="vessel"><option :value="0">全部渔船</option><option v-for="b in data.boats" :key="b.id" :value="b.id">{{b.number}} · {{b.name}}</option></select>
 <template v-if="tab==='记分流水'"><label>年度 <input type="number" v-model.number="year" min="1000" max="9999"></label><span>按发生日累计 · 达到 12 分触发 R-007</span></template>
 <template v-if="tab==='告警中心'">
 <select v-model="status"><option value="">全部状态</option><option v-for="s in ['OPEN','CLAIMED','CONFIRMED','DISMISSED','CLOSED']" :key="s" :value="s">{{labels[s]}}</option></select>
 <select v-model="kind"><option value="">全部事件</option><option v-for="s in ['OFFLINE','BAN','BOUNDARY','DISTANCE']" :key="s" :value="s">{{labels[s]}}</option></select>
 <label>首发 <input v-model="from" type="datetime-local"> 至 <input v-model="to" type="datetime-local"></label>
 </template>
 </div>
 <template v-if="tab==='记分流水'">
 <div class="line"><span v-for="r in totals" :key="r.b.id" class="total" :class="{red:r.total>=12}">{{r.b.number}}　<b>{{r.total}} 分</b></span></div>
 <div class="scroll"><table><thead><tr><th>船号 / 违规编号</th><th>类型</th><th>发生时间</th><th>记账时间</th><th>分值变化</th><th>状态</th><th>操作</th></tr></thead>
 <tbody><tr v-for="l in logs" :key="l.id"><td>{{boat(l.vessel_id)?.number}} · #{{l.violation_id}}</td><td>{{l.kind}}</td><td>{{time(l.happened_at)}}</td><td>{{time(l.created_at)}}</td><td><b :class="{red:l.delta>0}">{{l.delta>0?'+':''}}{{l.delta}}</b></td><td>{{l.delta<0?'冲销':l.status==='REVOKED'?'已撤销':'已记分'}}</td><td><ElButton link type="primary" @click="inspect('违规详情',l.violation_id)">查看记录</ElButton></td></tr></tbody></table></div>
 <p class="empty" v-if="!logs.length">本年度暂无记分流水</p>
 </template>
 <div class="board" v-if="tab==='整改看板'">
 <section v-for="(label,s) in states" :key="s">
 <h3>{{label}} · {{tasks(s).length}}</h3>
 <button class="card" v-for="t in tasks(s)" :key="t.id" @click="inspect('整改详情',t.id)">
 <b>#{{t.id}} · {{boat(t.vessel_id)?.number}}</b>
 <p>{{t.requirement}}</p>{{t.display_name}} · {{t.violation_id?'违规 #'+t.violation_id:'独立整改'}}
 <div :class="{red:late(t)}">{{late(t)?'已逾期':t.closed_at?'已销号':'截止'}} {{time(t.closed_at||t.deadline)}}</div></button>
 <p v-if="!tasks(s).length" class="empty">暂无任务</p>
 </section></div>
 <template v-if="tab==='告警中心'">
 <div class="scroll"><table><thead><tr><th>船号 / 航次</th><th>类型</th><th>首发时间</th><th>末次时间</th><th>状态</th><th>操作</th></tr></thead>
 <tbody><tr v-for="a in alerts" :key="a.id"><td>{{boat(a.vessel_id)?.number}} · {{a.voyage_no}}</td><td>{{labels[a.kind]}}</td><td>{{time(a.first_at)}}</td><td>{{time(a.last_at)}}</td><td>{{labels[a.status]}}</td><td><ElButton link type="primary" @click="inspect('告警详情',a.id)">查看告警</ElButton></td></tr></tbody></table></div>
 <p class="empty" v-if="!alerts.length">暂无匹配告警</p>
 </template>
 <div class="scroll" v-if="tab==='类型配置'"><table><thead><tr><th>监管港</th><th>类型</th><th>适用船型</th><th>分值</th><th>生效日</th><th>失效日</th><th>操作</th></tr></thead>
 <tbody><tr v-for="k in data.kinds" :key="k.id"><td>{{k.port_name}}</td><td>{{k.name}}</td><td>{{k.vessel_type==='*'?'全部':k.vessel_type}}</td><td>{{k.points}}</td><td>{{k.valid_from}}</td><td>{{k.valid_to||'长期'}}</td><td><ElButton link type="primary" v-if="!k.valid_to" @click="ending=k.id;open('END')">设置失效日期</ElButton></td></tr></tbody></table></div>
 </section>
 <ElDrawer v-model="drawerVisible" :title="drawer" size="min(640px,96vw)" destroy-on-close>
 <p v-if="issue&&!op" role="alert">{{issue}}</p>
 <template v-if="selected">
 <h3>{{boat(selected.vessel_id)?.number}} · {{selected.kind}} #{{selected.id}}</h3>
 <p>{{time(selected.happened_at)}} · 经办人 {{selected.display_name}}</p>
 <p>{{selected.facts}}</p>
 <p>依据 {{snapshot.basis.title}} V{{snapshot.basis.revision}} · {{snapshot.basis.clause}}</p>
 <p>{{snapshot.basis.content}}</p>
 <ElButton link type="primary" @click="download(selected.file_id,selected.file_name)">下载证据 · {{selected.file_name}}</ElButton>
 <template v-if="selected.alert_id"><p>来源告警 #{{selected.alert_id}} · 航次 {{selected.voyage_no}} · {{snapshot.alert.finding}}</p>
 <RouterLink v-if="auth.user?.permissions.includes('tracking:read')" :to="{path:'/tracking',query:{id:snapshot.alert.voyage_id}}">查看航迹</RouterLink>
 <details><summary>登记时的告警证据</summary>{{snapshot.alert.evidence}}</details></template>
 <h3>记分与冲销</h3><p v-for="l in selected.logs" :key="l.created_at">{{l.period_year}} 年 · {{l.delta}} 分 · {{l.reason}} · {{time(l.created_at)}}</p>
 <p v-for="t in data?.tasks.filter(t=>t.violation_id===selected?.id)" :key="t.id"><ElButton link type="primary" @click="inspect('整改详情',t.id)">整改 #{{t.id}} · {{states[t.status]}}</ElButton></p>
 <template v-if="boat(selected.vessel_id)?.managed&&!boat(selected.vessel_id)?.mine&&selected.status==='ACTIVE'">
 <ElButton type="primary" @click="open('ISSUE',undefined,selected)">下发整改</ElButton><ElButton type="danger" plain @click="open('REVERSE')">撤销违规</ElButton>
 </template></template>
 <template v-if="task">
 <h3>{{boat(task.vessel_id)?.number}} · {{states[task.status]}} #{{task.id}}</h3>
 <p>{{task.requirement}}</p><p :class="{red:late(task)}">{{task.display_name}} · 截止 {{time(task.deadline)}} {{late(task)?'已逾期':''}}</p>
 <template v-if="boat(task.vessel_id)?.mine&&can('submit')">
 <ElButton v-if="task.status==='PENDING'" type="primary" @click="open('ACCEPT')">确认整改</ElButton>
 <template v-if="task.status==='WORKING'"><ElButton @click="open('SAVE')">保存草稿</ElButton><ElButton type="primary" @click="open('SUBMIT')">提交复查</ElButton></template></template>
 <template v-if="task.status==='REVIEW'&&boat(task.vessel_id)?.managed&&!boat(task.vessel_id)?.mine">
 <ElButton @click="open('RETURN')">退回整改</ElButton><ElButton type="primary" @click="open('CLOSE')">复查销号</ElButton></template>
 <h3>整改与复查记录</h3>
 <div class="step" v-for="s in steps" :key="s.id"><b>{{names[s.action]}} · {{s.display_name}}</b>　{{time(s.created_at)}}<p>{{s.detail}}</p>
 <p v-if="s.completed_at">完成时间 {{time(s.completed_at)}}</p>
 <ElButton v-if="s.file_id" type="primary" link @click="download(s.file_id,s.file_name)">下载 {{s.file_name}}</ElButton></div>
 </template>
 <template v-if="alert">
 <h3>{{boat(alert.vessel_id)?.number}} · {{labels[alert.kind]}} · {{labels[alert.status]}}</h3>
 <p>{{alert.voyage_no}} · 首发 {{time(alert.first_at)}} · 末次 {{time(alert.last_at)}}</p>
 <p>触发 {{alert.occurrences}} 次 · {{alert.finding||'尚未填写结论'}}</p>
 <p>触发依据 {{evidence?.details?Object.values(evidence.details).join(' · '):'—'}}</p>
 <h3>首点附近航迹 · WGS84</h3><p v-if="!segment.length">告警时无定位点</p>
 <p v-for="p in segment" :key="p.id">{{p.id===evidence?.first?.id?'首点 · ':''}}{{time(p.sampled_at)}}　{{p.lon}}, {{p.lat}}</p>
 <p><RouterLink :to="{path:'/tracking',query:{id:alert.voyage_id}}">查看航次回放</RouterLink></p>
 <ElButton v-if="alert.status==='OPEN'" @click="open('CLAIM')">认领告警</ElButton>
 <template v-if="alert.status==='CLAIMED'&&String(alert.handler_id)===auth.user?.id"><ElButton type="primary" @click="open('CONFIRM')">确认告警</ElButton><ElButton @click="open('DISMISS')">关闭误报</ElButton></template>
 <ElButton v-if="alert.status==='CONFIRMED'" type="primary" @click="open('REGISTER',alert)">登记违规</ElButton>
 <ElButton v-if="alert.violation_id" @click="inspect('违规详情',alert.violation_id)">查看违规</ElButton>
 </template>
 </ElDrawer>
 <ElDialog :model-value="!!op" :title="names[op]" @close="op=''" width="min(550px,95vw)" destroy-on-close>
 <div class="fields">
 <label v-if="op==='PUBLISH'">监管港<select v-model="form.port" @change="form.type='*'"><option v-for="p in data?.ports" :key="p.id" :value="p.id">{{p.name}}</option></select></label>
 <label v-if="['REGISTER','ISSUE'].includes(op)">渔船<select v-model="form.vessel" :disabled="!!source||!!linked"><option v-for="b in ships" :key="b.id" :value="b.id">{{b.number}} · {{b.name}}</option></select></label>
 <template v-if="op==='REGISTER'">
 <div>经办人 {{auth.user?.name}}　{{source?'来源 '+source.voyage_no+' · 告警 #'+source.id:'手工登记'}}</div>
 <label>发生时间（北京时间）<input type="datetime-local" step="1" v-model="form.at" :disabled="!!source"></label>
 <label>违规类型<select v-model="form.kind"><option :value="0">请选择发生日有效的类型</option><option v-for="k in choices" :key="k.id" :value="k.id">{{k.name}} · {{k.points}} 分</option></select></label>
 <label>依据版本<select v-model="form.basis"><option :value="0">请选择依据</option><option v-for="b in data?.basis.filter(applicable)" :key="b.id" :value="b.id">{{b.title}} V{{b.revision}} · {{b.clause}}</option></select></label>
 </template>
 <template v-if="op==='ISSUE'"><span>责任人 {{ship?.ownerName}} · {{linked?'关联违规 #'+linked:'独立任务'}}</span>
 <label>隐患<ElInput v-model="form.hazard"/></label><label>整改期限<input type="datetime-local" v-model="form.deadline"></label></template>
 <template v-if="op==='PUBLISH'">
 <label>类型名称<ElInput v-model="form.name"/></label>
 <label>适用船型<select v-model="form.type"><option value="*">全部</option><option v-for="t in new Set(ships.filter(b=>b.port===form.port).map(b=>b.type))" :key="t">{{t}}</option></select></label>
 <label>分值<input type="number" min="1" max="99" v-model.number="form.points"></label><label>生效日<input type="date" v-model="form.start"></label></template>
 <label v-if="['PUBLISH','END'].includes(op)">失效日（当日起不再适用）<input type="date" v-model="form.end"></label>
 <p v-else-if="op==='ACCEPT'||op==='CLAIM'">确认接收并开始处理？</p>
 <label v-else>{{description}}<ElInput type="textarea" :rows="3" v-model="form.detail"/></label>
 <template v-if="['SAVE','SUBMIT'].includes(op)"><label>实际完成时间<input type="datetime-local" step="1" v-model="form.at"></label>
 <span v-if="form.draft">已沿用草稿附件 {{draft?.file_name}}，可上传替换。</span></template>
 <label v-if="['REGISTER','SAVE','SUBMIT'].includes(op)">证明材料（最大 3 MB）<input type="file" @change="file=($event.target as HTMLInputElement).files?.[0]"></label>
 <p v-if="op==='REVERSE'">将追加原年度反向流水，保留既有整改任务。</p>
 <p v-if="issue" role="alert">{{issue}}</p>
 </div>
 <template #footer><ElButton @click="op=''">取消</ElButton><ElButton type="primary" :loading="busy" @click="save">确认{{names[op]}}</ElButton></template>
 </ElDialog>
</main>
</template>
<style scoped>
.enforce{padding:20px 24px;color:#19354c;font-size:14px;font-variant-numeric:tabular-nums}
h2{font-size:22px}h3{margin:18px 0 10px;font-size:17px}p,details{margin:10px 0;line-height:1.7;overflow-wrap:anywhere;white-space:pre-wrap}
.line,.tabs{display:flex;align-items:center;gap:12px;flex-wrap:wrap;margin-bottom:16px}
.grow{flex:1;color:#50667c}.tabs{border-bottom:1px solid #dae4eb;gap:24px}
.tabs button{font-size:16px;color:#476078;padding:6px 0 14px;background:none;border:none;cursor:pointer}
.tabs .active{color:#075eb3;font-weight:600;border-bottom:3px solid #1269bd}
select,input{padding:6px 8px;background:white;color:#23445f;border:1px solid #becdda;border-radius:5px;font:inherit;min-width:0;max-width:100%}
.scroll{overflow:auto}table{width:100%;border-collapse:collapse;min-width:860px}th,td{text-align:left;padding:12px 10px;border-bottom:1px solid #e0e9ef;line-height:1.6}
th{background:#f0f5fa;color:#304960}.red{color:#b12f19}.total,.step{padding:10px 14px;background:#edf5fc;border-radius:6px}
.empty{text-align:center;padding:36px 0;color:#51697f}.fields,.fields label{display:grid;gap:10px;min-width:0}
.step{border-left:3px solid #2372ae;margin:10px 0}.board{display:grid;grid-template-columns:repeat(4,minmax(210px,1fr));gap:12px;overflow:auto}
.board section{padding:12px;background:#f0f5fa;border-radius:8px;min-height:300px}.board h3{margin:0 0 14px}
.card{font:inherit;line-height:1.7;color:inherit;background:white;width:100%;text-align:left;border:1px solid #cedeea;border-radius:7px;cursor:pointer;padding:12px;margin-bottom:10px}
.card:hover,.card:focus{border-color:#2372ae}.card p{display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}
</style>

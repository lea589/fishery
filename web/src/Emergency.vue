<script setup lang="ts">
import {computed,onMounted,ref} from 'vue'
import {useRoute} from 'vue-router'
import {ElButton,ElDialog,ElDrawer,ElInput,ElMessage,ElMessageBox,ElTag} from 'element-plus'
import {useSession} from './session'

interface Ship{id:number;vessel_no:string;name:string;port_id:number}
interface Job{ id:number;vessel_id:number;vessel_no:string;name:string;alert_id:number;weather_id:number;summary:string;severity:number;handler_id:number;reported_at:string;deadline:string;responded_at:string;status:string;version:number;port_id:number;location_text:string;display_name:string;escalated:number }
interface Board{now:string;ports:{id:number;name:string}[];ships:Ship[];handlers:{id:number;display_name:string;port_id:number}[];alerts:{id:number;kind:string;vessel_id:number;voyage_no:string}[];items:Job[]}
interface Step{id:number;action:string;created_at:string;detail:string;display_name:string;file_name:string}
interface Warning{id:number;source:string;revision:number;port:number;portName:string;kind:string;start:string;end:string;severity:number;area:{ground?:string;shape?:{coordinates:number[][][]}};body:string;latest:boolean;released:string}
interface Delivery{dedup:string;user_id:number;vessel_id:number;vessel_no:string;reason:string;display_name:string;confirmed_at:string;created_at:string;status:string;attempts:number}
interface Preview{targets:{vessel:number;voyage:number;number:string;ship:string;group:string;reason:string;contact:string}[];recipients:{vessel:number;user:number;name:string;enabled:boolean}[];token:string;deliveries:Delivery[]}
const session=useSession(),route=useRoute(),base='/emergency/',weather=base+'weather',jobs=base+'incidents'
const tab=ref('weather'),board=ref<Board>(),warnings=ref<Warning[]>([]),loading=ref(false),error=ref(''),issue=ref(''),busy=ref(false)
const selected=ref<Warning>(),preview=ref<Preview>(),job=ref<Job>(),steps=ref<Step[]>([]),drawer=ref(false),dialog=ref('')
const keyword=ref(''),level=ref(0),port=ref(0),from=ref(''),to=ref(''),status=ref('')
const levels=['','蓝色','黄色','橙色','红色'],priorities=['','低','中','高']
const states:Record<string,string>={WAITING:'待响应',HANDLING:'处置中',REVIEW:'待归档',ARCHIVED:'已归档'}
const actions:Record<string,string>={REPORT:'上报',ESCALATE:'超时升级',RESPOND:'首次响应',FINISH:'提交处置',ARCHIVE:'归档',CORRECT:'追加纠错'}
const groups:Record<string,string>={SEA:'在海',PLAN:'出港核验',CHECK:'人工核查'}
const kinds:Record<string,string>={OFFLINE:'船位失联',BAN:'进入禁区',DISTANCE:'离岸超距',BOUNDARY:'越界'}
const time=(s:string)=>s?.slice(0,19).replace('T',' ')||'—'
const live=(w:Warning)=>w.latest&&!w.released&&w.end>(board.value?.now||'')
const state=(w:Warning)=>w.released?'已解除':!w.latest?'历史版':!live(w)?'已到期':w.start>board.value!.now?'即将生效':'生效中'
const late=(j:Job)=>(j.responded_at||board.value!.now)>j.deadline
const list=computed(()=>warnings.value.filter(w=>(!port.value||w.port===port.value)&&(!level.value||level.value===w.severity)
  &&(!from.value||w.end>from.value)&&(!to.value||w.start<to.value)&&(w.source+w.kind+w.portName+(w.area.ground||'')).includes(keyword.value.trim())))
const items=computed(()=>board.value?.items.filter(j=>(!port.value||j.port_id===port.value)&&(!status.value||j.status===status.value)
  &&(j.vessel_no+j.name+j.summary+j.display_name).includes(keyword.value.trim()))||[])
const recipients=computed(()=>preview.value?.recipients||[])
const delivery=(vessel:number,user:number)=>preview.value?.deliveries.find(d=>d.vessel_id===vessel&&d.user_id===user&&!d.dedup.includes('CLEAR'))
const pending=computed(()=>recipients.value.filter(r=>!delivery(r.vessel,r.user)).length)
const failed=computed(()=>preview.value?.deliveries.filter(d=>d.status==='FAILED').length||0)
const recipientsFor=(id:number)=>recipients.value.filter(r=>r.vessel===id).map(r=>r.name+(r.enabled?'':'（账号停用）')).join('、')
const blank=()=>({port:board.value?.ports[0]?.id||0,source:'',revision:1,kind:'台风',severity:3,ground:'',polygon:'',start:'',end:'',body:''})
const form=ref(blank()),report=ref({vessel:0,handler:0,severity:3,alert:0,location:'',summary:'',weather:0})
const handlers=computed(()=>board.value?.handlers.filter(h=>h.port_id===board.value?.ships.find(s=>s.id===report.value.vessel)?.port_id)||[])
const detail=ref(''),result=ref(''),file=ref<File>(),op=ref('')
let seq=0
async function refresh(){
  const n=++seq
  loading.value=true;error.value=''
  try{
    const [b,w]=await Promise.all([session.api<Board>(jobs),session.api<Warning[]>(weather)])
    if(n!==seq)return
    board.value=b;warnings.value=w
  }catch(e){if(n===seq){error.value=(e as Error).message;board.value=undefined;drawer.value=false}}
  finally{if(n===seq)loading.value=false}
}
function change(next:string){tab.value=next;keyword.value='';level.value=0;port.value=0;from.value='';to.value='';status.value=''}
async function inspect(w?:Warning,j?:Job){
  const n=++seq
  selected.value=w;job.value=j;preview.value=undefined;steps.value=[];issue.value='';drawer.value=true
  try{
    if(w){const data=await session.api<Preview>(weather+'/'+w.id);if(n===seq)preview.value=data}
    if(j){const data=await session.api<Step[]>(jobs+'/'+j.id);if(n===seq)steps.value=data}
  }catch(e){if(n===seq)issue.value=(e as Error).message}
}
async function reloadDetail(){
  await refresh()
  const w=warnings.value.find(x=>x.id===selected.value?.id),j=board.value?.items.find(x=>x.id===job.value?.id)
  if(board.value&&(w||j))await inspect(w,j)
}
function edit(w?:Warning){
  form.value=w?{...blank(),port:w.port,source:w.source,kind:w.kind,severity:w.severity,revision:w.revision+1,
    ground:w.area.ground||'',polygon:w.area.shape?JSON.stringify(w.area.shape.coordinates[0]):'',start:w.start.slice(0,16),end:w.end.slice(0,16),body:w.body}:blank()
  issue.value='';dialog.value='发布预警'
}
function create(vessel=0,alert=0,warning=0){
  report.value={vessel,handler:0,severity:3,alert,weather:warning,location:'',summary:''}
  issue.value='';dialog.value='上报应急事件'
}
function act(action:string){
  op.value=action;detail.value='';result.value='';file.value=undefined;issue.value='';dialog.value=actions[action]
}
async function send(clear=false){
  const w=selected.value!,data=preview.value!
  try{
    await ElMessageBox.confirm(clear?'将向本事件历次已送达的接收人发送解除通知。':
      '请核对联系人。涉及 '+new Set(data.recipients.map(r=>r.vessel)).size+' 艘在海船、'+data.recipients.length+' 条接收关系，已发送的不会重复投递。',
      clear?'解除预警':'确认定向发送',{confirmButtonText:clear?'确认解除':'确认发送',cancelButtonText:'取消'})
  }catch{return}
  busy.value=true
  try{
    await session.api(weather+'/'+w.id+(clear?'/release':'/send'),{token:data.token})
    await reloadDetail();ElMessage.success('已处理，请核对发送记录')
  }catch(e){issue.value=(e as Error).message}finally{busy.value=false}
}
function readFile(f:File){
  if(f.size<1||f.size>3145728)throw Error('附件须在 3 MB 以内')
  return new Promise<string>((resolve,reject)=>{
    const reader=new FileReader()
    reader.onload=()=>resolve(String(reader.result).split(',')[1])
    reader.onerror=()=>reject(Error('无法读取附件'))
    reader.readAsDataURL(f)
  })
}
async function download(s:Step){
  try{
    const data=await session.api<string>(jobs+'/'+job.value!.id+'/files/'+s.id)
    const a=document.createElement('a');a.href='data:application/octet-stream;base64,'+data;a.download=s.file_name;a.click()
  }catch(e){ElMessage.error((e as Error).message)}
}
async function save(){
  busy.value=true;issue.value=''
  try{
    let id:number
    if(dialog.value==='发布预警'){
      const {polygon,...fields}=form.value
      if(!fields.start||!fields.end||fields.end<=fields.start)throw Error('请核对预警有效期')
      const shape=polygon.trim()?{type:'Polygon',coordinates:[JSON.parse(polygon)]}:null
      id=await session.api<number>(weather,{...fields,shape});change('weather')
    }else if(dialog.value==='上报应急事件'){
      const r=report.value
      if(!r.handler||!r.vessel)throw Error('请选择渔船和责任人')
      id=await session.api<number>(jobs,{...r,alert:r.alert||null,weather:r.weather||null});change('jobs')
    }else{
      id=job.value!.id
      const attachment=file.value?{filename:file.value.name,content:await readFile(file.value)}:{}
      await session.api(jobs+'/'+id,{action:op.value,version:job.value!.version,detail:detail.value,result:result.value,...attachment})
    }
    dialog.value='';await refresh()
    if(!board.value)return
    if(tab.value==='weather')await inspect(warnings.value.find(w=>w.id===id))
    else await inspect(undefined,board.value.items.find(j=>j.id===id))
  }catch(e){issue.value=e instanceof SyntaxError?'多边形须为经纬度数组':(e as Error).message}finally{busy.value=false}
}
onMounted(async()=>{
  await refresh()
  if(route.query.weather){
    const w=warnings.value.find(w=>w.id===Number(route.query.weather))
    if(w)await inspect(w)
    else ElMessage.warning('历史事件不在当前可查看范围')
  }
  if(route.query.alert||route.query.incident){
    change('jobs')
    const a=board.value?.alerts.find(a=>a.id===Number(route.query.alert))
    const j=board.value?.items.find(j=>j.id===Number(route.query.incident)||j.alert_id===Number(route.query.alert))
    if(j)await inspect(undefined,j)
    else if(a)create(a.vessel_id,a.id)
    else ElMessage.warning('该来源不可用或已超出管辖范围')
  }
})
</script>
<template>
<main class="emergency">
  <div class="line">
    <h2>气象与应急</h2><ElTag type="warning">教学模拟</ElTag>
    <span class="muted grow">北京时间 {{time(board?.now||'')}}</span>
    <ElButton :loading="loading" @click="refresh">刷新</ElButton>
    <ElButton v-if="board" type="primary" @click="tab==='weather'?edit():create()">{{tab==='weather'?'录入预警':'上报事件'}}</ElButton>
  </div>
  <p v-if="error" role="alert">{{error}}</p>
  <div v-else-if="!board">正在加载管辖港数据…</div>
  <section class="panel" v-else>
    <div class="tabs">
      <button :class="{current:tab==='weather'}" @click="change('weather')">气象预警 · {{warnings.filter(live).length}} 条有效或待生效</button>
      <button :class="{current:tab==='jobs'}" @click="change('jobs')">应急工单 · {{board.items.filter(i=>i.status==='WAITING').length}} 待响应</button>
    </div>
    <div class="line">
      <ElInput class="search" clearable v-model="keyword" :placeholder="tab==='weather'?'来源号、类型、地区或渔场':'船号、船名、摘要或责任人'"/>
      <select v-model="port" aria-label="监管港"><option :value="0">全部监管港</option><option v-for="p in board.ports" :key="p.id" :value="p.id">{{p.name}}</option></select>
      <template v-if="tab==='weather'">
        <select v-model="level" aria-label="等级"><option v-for="(l,i) in levels" :key="i" :value="i">{{l||'全部等级'}}</option></select>
        <label>有效时段 <input type="datetime-local" v-model="from"> 至 <input type="datetime-local" v-model="to"></label>
      </template>
      <select v-else v-model="status"><option value="">全部状态</option><option v-for="(s,k) in states" :key="k" :value="k">{{s}}</option></select>
      <ElButton @click="change(tab)">重置</ElButton>
    </div>
    <p role="alert" v-if="tab==='weather'&&from&&to&&from>=to">结束时间应晚于开始时间</p>
    <div class="scroll">
      <table v-if="tab==='weather'">
        <thead><tr><th>来源事件 / 版本</th><th>预警类型</th><th>监管港 / 范围</th><th>有效时段</th><th>状态</th><th>操作</th></tr></thead>
        <tbody><tr v-for="w in list" :key="w.id">
          <td><b>{{w.source}}</b> · V{{w.revision}}</td>
          <td><ElTag :type="w.severity>=4?'danger':w.severity>=2?'warning':'primary'">{{levels[w.severity]}}</ElTag> {{w.kind}}</td>
          <td>{{w.portName}} · {{w.area.ground}} {{w.area.shape?'多边形':''}}</td>
          <td>{{time(w.start)}}<br>{{time(w.end)}}</td><td>{{state(w)}}</td>
          <td><ElButton link type="primary" @click="inspect(w)">影响与通知</ElButton><ElButton link type="primary" v-if="w.latest" @click="edit(w)">更新版本</ElButton></td>
        </tr></tbody>
      </table>
      <table v-else>
        <thead><tr><th>工单 / 船号</th><th>等级</th><th>位置与摘要</th><th>责任人</th><th>首响截止</th><th>状态</th><th>操作</th></tr></thead>
        <tbody><tr v-for="j in items" :key="j.id">
          <td>#{{j.id}} · {{j.vessel_no}}</td><td>{{priorities[j.severity]}}</td>
          <td class="summary">{{j.location_text}}<br>{{j.summary}}</td><td>{{j.display_name}}</td>
          <td :class="{danger:late(j)}">{{time(j.deadline)}}<br>{{late(j)?'首响超时':''}}{{j.escalated?' · 已升级':''}}</td>
          <td>{{states[j.status]}}</td><td><ElButton type="primary" link @click="inspect(undefined,j)">查看工单</ElButton></td>
        </tr></tbody>
      </table>
    </div>
    <p class="empty" v-if="!loading&&!(tab==='weather'?list.length:items.length)">{{keyword||port||status||level||from||to?'没有符合条件的记录':tab==='weather'?'暂无预警，录入后可预览在海船和接收人。':'暂无工单，可手工上报或从船位告警上报。'}}</p>
  </section>
  <ElDrawer v-model="drawer" size="min(760px,95vw)" :title="selected?'影响与通知':'应急工单'" destroy-on-close>
    <div class="line"><ElButton :loading="loading" @click="reloadDetail">刷新详情</ElButton>
      <span class="muted">数据截至 {{time(board?.now||'')}}</span></div>
    <p v-if="issue&&!dialog" role="alert">{{issue}}</p>
    <template v-if="selected&&preview">
      <h3>{{selected.source}} V{{selected.revision}} · {{selected.kind}} {{levels[selected.severity]}} · {{state(selected)}}</h3>
      <p>{{selected.portName}} · {{time(selected.start)}} 至 {{time(selected.end)}}</p>
      <p>{{selected.area.ground||''}} {{selected.area.shape?'WGS84 '+JSON.stringify(selected.area.shape.coordinates):''}}</p>
      <p class="note">{{selected.body}}</p>
      <template v-if="live(selected)">
        <h3>当前影响 · 在海 {{preview.targets.filter(t=>t.group==='SEA').length}} 艘</h3>
        <p>计划命中仅供 R-008 核验，人工核查项不自动发送。</p>
        <table v-if="preview.targets.length"><thead><tr><th>船舶 / 航次</th><th>匹配原因</th><th>报备联系人 / 站内接收人</th></tr></thead>
          <tbody><tr v-for="t in preview.targets" :key="t.voyage"><td>{{t.ship}}<br>{{t.number}}</td><td>{{groups[t.group]}} · {{t.reason}}</td>
            <td>{{t.contact||'—'}}<br>{{recipientsFor(t.vessel)||'—'}}</td></tr></tbody></table>
        <p v-else>当前无匹配对象。</p>
      </template>
      <h3>送达与回执</h3>
      <p>待发送 {{pending}} · 已发送未确认 {{preview.deliveries.filter(d=>d.status==='SENT'&&!d.confirmed_at).length}} · 已确认 {{preview.deliveries.filter(d=>d.confirmed_at).length}} · 失败 {{failed}}</p>
      <div class="line">
        <ElButton v-if="live(selected)" type="primary" :disabled="!recipients.length" :loading="busy" @click="send()">{{failed?'重试发送':'定向发送'}}</ElButton>
        <ElButton v-if="selected.latest&&(!selected.released||preview.deliveries.some(d=>d.dedup.includes('CLEAR')&&d.status==='FAILED'))" :loading="busy" @click="send(true)">{{selected.released?'重试解除通知':'解除预警'}}</ElButton>
      </div>
      <table v-if="preview.deliveries.length"><thead><tr><th>船号 / 接收人</th><th>通知与状态</th><th>回执时间</th><th>操作</th></tr></thead>
        <tbody><tr v-for="d in preview.deliveries" :key="d.dedup+d.user_id">
          <td>{{d.vessel_no}} · {{d.display_name}}<br>{{d.reason}}</td><td>{{d.dedup.includes('CLEAR')?'解除':'预警'}} · {{d.status==='FAILED'?'失败':d.confirmed_at?'已确认':'已发送'}}<br>{{d.attempts}} 次尝试</td>
          <td>{{time(d.confirmed_at)}}</td><td><ElButton v-if="!d.dedup.includes('CLEAR')" link type="primary" @click="create(d.vessel_id,0,selected.id)">上报事件</ElButton></td>
        </tr></tbody></table>
    </template>
    <template v-if="job">
      <h3>#{{job.id}} · {{job.vessel_no}} {{job.name}} · {{states[job.status]}}</h3>
      <p>{{priorities[job.severity]}}等级 · 责任人 {{job.display_name}} · {{job.location_text}}</p>
      <p class="note">{{job.summary}}</p>
      <p>来源 {{job.alert_id?'告警 #'+job.alert_id:job.weather_id?'气象预警 #'+job.weather_id:'手工上报'}}</p>
      <p>上报 {{time(job.reported_at)}} · 首响截止 {{time(job.deadline)}}</p>
      <p :class="{danger:late(job)}">{{job.responded_at?'首响耗时 '+Math.floor((Date.parse(job.responded_at)-Date.parse(job.reported_at))/1000)+' 秒':'尚未响应'}} {{late(job)?' · 已超时':''}}</p>
      <template v-if="String(job.handler_id)===session.user?.id">
        <ElButton v-if="job.status==='WAITING'" type="primary" @click="act('RESPOND')">首次响应</ElButton>
        <ElButton v-if="job.status==='HANDLING'" type="primary" @click="act('FINISH')">提交处置</ElButton>
      </template>
      <ElButton v-if="job.status==='REVIEW'" type="primary" @click="act('ARCHIVE')">归档</ElButton>
      <ElButton v-if="job.status==='ARCHIVED'" @click="act('CORRECT')">追加纠错</ElButton>
      <h3>处置时间线</h3>
      <div class="step" v-for="s in steps" :key="s.id"><b>{{actions[s.action]}} · {{s.display_name||'系统'}}</b>　{{time(s.created_at)}}<p>{{s.detail}}</p>
        <ElButton v-if="s.file_name" link type="primary" @click="download(s)">下载 {{s.file_name}}</ElButton>
      </div>
    </template>
  </ElDrawer>
  <ElDialog :model-value="!!dialog" :title="dialog" width="min(590px,95vw)" @close="dialog=''" destroy-on-close>
    <div class="fields" v-if="dialog==='发布预警'">
      <label>监管港<select v-model="form.port"><option v-for="p in board?.ports" :value="p.id" :key="p.id">{{p.name}}</option></select></label>
      <label>等级<select v-model="form.severity"><option v-for="i in 4" :key="i" :value="i">{{levels[i]}}</option></select></label>
      <label>来源事件号<ElInput v-model="form.source" placeholder="例如 ZJ-001"/></label>
      <label>版本<input type="number" min="1" v-model.number="form.revision"></label>
      <label>类型<ElInput v-model="form.kind"/></label>
      <label>渔场<ElInput v-model="form.ground" placeholder="与报备渔场一致"/></label>
      <label>开始（北京时间）<input type="datetime-local" v-model="form.start"></label>
      <label>结束（北京时间）<input type="datetime-local" v-model="form.end"></label>
      <label class="wide">影响多边形（与渔场至少填写一项）<ElInput v-model="form.polygon" placeholder="WGS84 闭合数组，如 [[110,20],[111,20],[111,21],[110,20]]"/></label>
      <label class="wide">通知正文<ElInput v-model="form.body" type="textarea" :rows="3" placeholder="填写影响、避险要求及联系方式"/></label>
      <p class="wide">发布后立即参与出海核验。同港同号的新版本替代旧版，需另行确认发送。</p>
    </div>
    <div class="fields" v-else-if="dialog==='上报应急事件'">
      <label>渔船<select v-model="report.vessel" :disabled="!!report.weather" @change="report.handler=0;report.alert=0"><option :value="0">请选择</option><option v-for="s in board?.ships" :key="s.id" :value="s.id">{{s.vessel_no}} {{s.name}}</option></select></label>
      <label v-if="!report.weather">关联告警<select v-model="report.alert"><option :value="0">手工上报</option><option v-for="a in board?.alerts.filter(a=>a.vessel_id===report.vessel)" :value="a.id" :key="a.id">#{{a.id}} {{a.voyage_no}} {{kinds[a.kind]||a.kind}}</option></select></label>
      <p v-else>气象预警 #{{report.weather}}</p>
      <label>等级<select v-model="report.severity"><option v-for="i in 3" :key="i" :value="i">{{priorities[i]}}</option></select></label>
      <label>责任人<select v-model="report.handler"><option :value="0">请选择</option><option v-for="h in handlers" :key="h.id" :value="h.id">{{h.display_name}}</option></select></label>
      <label class="wide">位置<ElInput v-model="report.location" placeholder="海域或经纬度"/></label>
      <label class="wide">事件摘要<ElInput type="textarea" :rows="3" v-model="report.summary"/></label>
    </div>
    <div v-else class="fields">
      <label class="wide">{{op==='FINISH'?'处置经过':dialog+'说明'}}<ElInput type="textarea" :rows="3" v-model="detail"/></label>
      <template v-if="op==='FINISH'">
        <label class="wide">处置结果<ElInput v-model="result"/></label>
        <label class="wide">附件（可选，最大 3 MB）<input type="file" @change="file=($event.target as HTMLInputElement).files?.[0]"></label>
      </template>
    </div>
    <p role="alert" v-if="issue">{{issue}}</p>
    <template #footer><ElButton @click="dialog=''">取消</ElButton><ElButton type="primary" :loading="busy" @click="save">确认{{dialog}}</ElButton></template>
  </ElDialog>
</main>
</template>
<style scoped>
.emergency{padding:20px 24px;color:#19354c;font-size:14px;font-variant-numeric:tabular-nums}
h2{font-size:22px}h3{font-size:17px;margin:20px 0 10px}p{margin:10px 0;line-height:1.7;overflow-wrap:anywhere;white-space:pre-wrap}
.line,.tabs{display:flex;align-items:center;gap:12px;flex-wrap:wrap;margin-bottom:16px}
.grow{flex:1;margin:0}.tabs{border-bottom:1px solid #dae4eb;gap:24px}
.tabs button{font-size:16px;color:#476078;padding:6px 0 14px;background:none;border:none;cursor:pointer}
.tabs .current{color:#075eb3;font-weight:600;border-bottom:3px solid #1269bd}
.search{width:235px}select,input{padding:6px 8px;background:white;color:#23445f;border:1px solid #becdda;border-radius:5px;font:inherit;min-width:0}
.scroll{overflow:auto}table{width:100%;border-collapse:collapse}th,td{text-align:left;padding:12px 10px;border-bottom:1px solid #e0e9ef;line-height:1.65;overflow-wrap:anywhere}
th{background:#f0f5fa;color:#304960}.scroll table{min-width:830px}.summary{max-width:260px}.danger{color:#b12f19}
.empty{text-align:center;padding:52px;color:#51697f}.fields{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px}
.fields label{display:grid;gap:6px}.wide{grid-column:1/-1}.note,.step{padding:12px 16px;background:#f2f7fb;border-left:3px solid #2271af;margin:10px 0}
@media(max-width:720px){.fields{grid-template-columns:1fr}.emergency{padding:12px}}
</style>

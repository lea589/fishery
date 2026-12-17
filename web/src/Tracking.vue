<script setup lang="ts">
import {computed,ref,onMounted,onUnmounted,watch} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {ElButton,ElDialog,ElInput,ElMessage,ElMessageBox,ElSlider,ElTag} from 'element-plus'
import {useSession} from './session'
import AmapView from './AmapView.vue'
const online=ref(true),mapStatus=ref('正在连接高德'),attempt=ref(0)
function switchMap(){
  online.value=mapStatus.value!=='高德地图'&&mapStatus.value!=='正在连接高德'
  mapStatus.value=online.value?'正在连接高德':'本地示意图'
  attempt.value++
}
type Coord=[number,number]
interface Ship{id:number;voyage_no:string;state:string;port:string;name:string;vessel_no:string;staff:number;risks:number;pending:number;lon:number|null;lat:number;departed_at:string}
interface Fix{id:number;lon:number;lat:number;sampled_at:string;speed_kn:number;heading:number}
interface Risk{id:number;kind:string;status:string;handler_id:number;display_name:string;finding:string;first_at:string;last_at:string;occurrences:number;recovered_at:string;evidence:{first?:{id:number};details?:Record<string,unknown>}}
interface Area{id:number;name:string;kind:string;code:string;revision:number;start:string;end:string;shape:{type:string;coordinates:any;geometry?:Area['shape']}}
interface Data{fleet:Ship[];fences:Area[];time:string}
interface Detail{points:Fix[];alerts:Risk[];minutes:number}
const router=useRouter(),auth=useSession(),route=useRoute(),api='/tracking'
const can=(key:string)=>auth.user?.permissions.includes('tracking:'+key)
const data=ref<Data>(),info=ref<Detail>(),selected=ref(Number(route.query.id)||0)
const query=ref(''),port=ref(''),risk=ref(''),history=ref(false),error=ref('')
const replay=ref(false),index=ref(0),playing=ref(false),speed=ref(1)
const fleet=computed(()=>data.value?.fleet.filter(v=>(history.value||v.state==='AT_SEA')&&(!port.value||v.port===port.value)
  &&(v.name+v.vessel_no+v.voyage_no).includes(query.value.trim())&&(!risk.value||(risk.value==='active'?v.risks:v.pending)))||[])
const ship=computed(()=>fleet.value.find(v=>v.id===selected.value))
const points=computed(()=>info.value?.points||[])
const current=computed(()=>replay.value?points.value[index.value]:points.value.at(-1))
const time=(s?:string)=>s?.replace('T',' ').slice(0,19)||'—'
const stale=computed(()=>ship.value&&data.value&&info.value&&Date.parse(data.value.time)-Date.parse(current.value?.sampled_at||ship.value.departed_at)>info.value.minutes*60000)
const manage=computed(()=>ship.value?.staff&&can('manage')&&!replay.value)
const labels:Record<string,string>={BAN:'禁区',WORK:'作业区',PORT:'港区',COAST:'海岸线',BOUNDARY:'作业区越界',OFFLINE:'船位失联',DISTANCE:'离岸超距',OPEN:'待认领',CLAIMED:'核实中',DISMISSED:'误报关闭',CONFIRMED:'已确认',AT_SEA:'在海',RETURNED:'待核销',CLOSED:'已核销'}
function evidence(d:Record<string,unknown>){
  if(d.minutes)return '计时起点 '+time(String(d.from))+' · 阈值 '+d.minutes+' 分钟'
  if(d.coast)return d.coast+' · 距岸 '+Math.round(Number(d.metres))+' 米 / 上限 '+d.limit+' 米'
  return Object.values(d).join(' · ')
}
const colors:Record<string,string>={BAN:'#bb3d33',WORK:'#087761',PORT:'#195fc0',COAST:'#856032'}
let generation=0,poll=0,ticker=0,simTimer=0,run=0
async function refresh(){
  const token=++generation
  try{
    const result=await auth.api<Data>(api)
    if(token!==generation)return
    data.value=result
    if(!ship.value&&selected.value&&route.query.id&&!query.value&&!port.value&&!risk.value&&result.fleet.some(v=>v.id===selected.value&&v.state!=='AT_SEA'))history.value=true
    if(ship.value?.state!=='AT_SEA'&&sim.value)stop()
    if(!ship.value){choose(fleet.value[0]?.id||0,false)}
    if(selected.value){
      const detail=await auth.api<Detail>(api+'/'+selected.value)
      if(token!==generation)return
      info.value=detail
    }
    error.value=''
  }catch(e){if(token===generation){error.value=(e as Error).message;info.value=undefined;data.value=undefined;stop()}}
}
function choose(id:number,load=true){
  stop();playing.value=false;replay.value=false;index.value=0;info.value=undefined;selected.value=id
  dialog.value=''
  if(load)void refresh()
}
watch([port,query,risk,history],()=>{if(!ship.value)choose(fleet.value[0]?.id||0)})
onMounted(()=>{void refresh();poll=window.setInterval(()=>{if(!replay.value)void refresh()},10000)})
onUnmounted(()=>{generation++;stop();clearInterval(poll);clearInterval(ticker)})
watch([playing,speed],()=>{
  clearInterval(ticker)
  if(!playing.value)return
  if(index.value>=points.value.length-1)index.value=0
  ticker=window.setInterval(()=>{if(index.value<points.value.length-1)index.value++;else playing.value=false},1000/speed.value)
})
function playback(at=0){
  generation++;
  stop();playing.value=false;replay.value=true;index.value=at
}
function locate(a:Risk){
  const i=points.value.findIndex(p=>p.id===a.evidence.first?.id)
  if(i<0){ElMessage.info('告警时没有采样位置');return}
  playback(i)
}
const lines=computed(()=>{
  const at=replay.value?current.value?.sampled_at:data.value?.time
  return (data.value?.fences||[]).filter(a=>at&&Date.parse(a.start)<=Date.parse(at)&&(!a.end||Date.parse(a.end)>Date.parse(at))).flatMap(a=>{
    const g=a.shape?.geometry||a.shape
    if(!Array.isArray(g?.coordinates))return []
    const paths:Coord[][]=g.type==='LineString'?[g.coordinates]:g.type==='Polygon'?g.coordinates:g.type==='MultiPolygon'?g.coordinates.flat():[]
    return g.type==='MultiPolygon'?(g.coordinates as Coord[][][]).map(paths=>({paths,a})):[{paths,a}]
  })
})
const visible=computed(()=>replay.value?[]:fleet.value.filter(v=>v.lon!=null&&v.state==='AT_SEA'))
const project=computed(()=>{
  const all:Coord[]=lines.value.flatMap(l=>l.paths.flat())
  points.value.forEach(p=>all.push([p.lon,p.lat]))
  visible.value.forEach(p=>all.push([p.lon!,p.lat]))
  let x=180,y=90,X=-180,Y=-90
  for(const [a,b] of all){x=Math.min(x,a);X=Math.max(X,a);y=Math.min(y,b);Y=Math.max(Y,b)}
  const k=Math.max(.01,Math.cos((Y+y)*Math.PI/360)),s=Math.min(540/Math.max(.01,(X-x)*k),360/Math.max(.01,Y-y))
  return (a:number,b:number)=>[300+(a-(x+X)/2)*s*k,210-(b-(y+Y)/2)*s]
})
const trail=computed(()=>points.value.slice(0,replay.value?index.value+1:undefined).map(p=>project.value(p.lon,p.lat).join(',')).join(' '))
const dialog=ref(''),issue=ref(''),busy=ref(false)
const form=ref({name:'',code:'',kind:'BAN',start:'',end:''})
const testZone='[[110,20],[111,20],[111,21],[110,21],[110,20]]'
const seaZone='[[111.2,20.4],[111.4,20.4],[111.4,20.6],[111.2,20.6],[111.2,20.4]]'
const shape=ref(testZone)
const testRoute='[[109,20.5],[110,20.5],[110.5,20.5],[112,20.5],[110.5,20.5]]'
const seaRoute='[[111.1,20.46],[111.2,20.48],[111.3,20.51],[111.5,20.54],[111.36,20.56]]'
const coords=ref(testRoute)
const rate=ref(1),sim=ref(''),cursor=ref(0)
function open(mode:string){if(mode==='模拟路线')stop();issue.value='';dialog.value=mode}
function stop(state=''){run++;clearTimeout(simTimer);sim.value=state}
async function publish(){
  busy.value=true
  try{
    const f=form.value,c=JSON.parse(shape.value),line=f.kind==='COAST'
    await auth.api(api+'/fences',{...f,start:f.start||null,end:f.end||null,shape:{type:line?'LineString':'Polygon',coordinates:line?c:[c]}})
    dialog.value='';ElMessage.success('围栏已发布');await refresh()
  }catch(e){issue.value=(e as Error).message}finally{busy.value=false}
}
async function simulate(resume=false){
  const id=selected.value,token=++run
  try{
    const path:Coord[]=JSON.parse(coords.value)
    if(!Array.isArray(path)||!path.length||path.some(c=>!Array.isArray(c)||c.length!==2||!c.every(Number.isFinite)||Math.abs(c[0])>180||Math.abs(c[1])>90))throw Error('请填写有效经纬度数组')
    if(!resume)cursor.value=0
    busy.value=true
    const deviceNo=await auth.api<string>(api+'/'+id+'/device',{})
    if(token!==run)return
    dialog.value='';sim.value='发送中'
    async function send(){
      if(token!==run)return
      const [lon,lat]=path[cursor.value]
      try{
        const res=await auth.api<{items:{reason:string}[];accepted:number}>('/positions/batch',{source:'SIM',points:[{deviceNo,msgNo:crypto.randomUUID(),sampledAt:new Date().toISOString(),lon,lat,speedKn:8,heading:90}]})
        if(token!==run)return
        if(!res.accepted)throw Error(res.items[0].reason)
        cursor.value++
        await refresh()
        if(token!==run)return
        if(cursor.value===path.length)stop('已完成')
        else simTimer=window.setTimeout(send,10000/rate.value)
      }catch(e){if(token===run){stop();ElMessage.error((e as Error).message)}}
    }
    void send()
  }catch(e){issue.value=(e as Error).message;ElMessage.error(issue.value)}finally{busy.value=false}
}
async function handle(a:Risk,action:string){
  const id=selected.value
  try{
    const reason=action==='CLAIM'?'':(await ElMessageBox.prompt('填写核实结论或误报原因',action==='CONFIRM'?'确认告警':'关闭误报',{inputPattern:/\S/,inputErrorMessage:'不能为空'})).value
    await auth.api(api+'/'+id+'/alerts/'+a.id,{action,reason});await refresh()
  }catch(e){if(e instanceof Error)ElMessage.error(e.message)}
}
</script>
<template>
<section class="tracking">
  <div class="bar"><h2>船位监控</h2><ElTag type="warning">教学模拟 · 北京时间</ElTag>
    <span class="grow">{{time(data?.time)}}</span>
    <ElButton v-if="can('publish')&&!replay" @click="open('发布围栏')">发布围栏</ElButton>
    <ElButton @click="refresh" :disabled="replay">刷新</ElButton>
  </div>
  <p v-if="error" role="alert">{{error}}</p>
  <p v-else-if="!data">正在获取船位…</p>
  <div class="panels" v-else>
    <div class="side">
      <strong>航次 · {{fleet.length}}</strong>
      <ElInput v-model="query" clearable placeholder="船号、船名或航次"/>
      <select v-model="port" aria-label="监管港"><option value="">全部监管港</option><option v-for="p in new Set(data.fleet.map(v=>v.port))" :key="p">{{p}}</option></select>
      <select v-model="risk" aria-label="风险"><option value="">全部风险状态</option><option value="active">有未恢复告警</option><option value="pending">有未结告警</option></select>
      <label><input type="checkbox" v-model="history"> 包含回港航次</label>
      <button v-for="v in fleet" :key="v.id" :class="{chosen:v.id===selected}" @click="choose(v.id)">
        <b>{{v.vessel_no}} · {{v.name}}</b><br>{{v.port}} · {{v.voyage_no}}<br>
        {{labels[v.state]}}　<span :class="{red:v.pending}">{{v.pending}} 未结</span>
      </button>
      <p v-if="!fleet.length">{{data.fleet.length?'无匹配航次':'暂无已出港航次'}}</p>
    </div>
    <article>
      <div class="bar"><b>{{replay?'历史回放 · 只读':ship?.state==='AT_SEA'?'在海船位':'航迹示意'}}</b><span class="grow">{{mapStatus}}{{online&&mapStatus!=='高德地图'?' · 本地示意图':''}}</span>
        <ElButton link type="primary" @click="switchMap">{{mapStatus==='高德地图'||mapStatus==='正在连接高德'?'切换示意图':'使用高德'}}</ElButton>
      </div>
      <div class="sea">
        <AmapView v-if="online" :key="attempt" :selected="selected" :areas="lines" :colors="colors"
          :ships="visible" :track="points" :cursor="replay?index:points.length-1" @choose="choose" @status="mapStatus=$event"/>
        <svg v-if="mapStatus!=='高德地图'" viewBox="0 0 600 420" aria-label="教学船位示意图">
          <template v-for="({a,paths},i) in lines" :key="i">
            <path :d="paths.map(path=>'M'+path.map(c=>project(...c).join(',')).join(' ')+(a.kind==='COAST'?'':'Z')).join(' ')"
              :stroke="colors[a.kind]" stroke-width="2" :fill="a.kind==='COAST'?'none':colors[a.kind]" fill-opacity=".13" fill-rule="evenodd">
              <title>{{a.name}} V{{a.revision}}</title>
            </path>
            <text v-if="paths[0]?.length" :x="project(...paths[0][0])[0]" :y="project(...paths[0][0])[1]-7" :fill="colors[a.kind]">{{a.name}} V{{a.revision}}</text>
          </template>
          <polyline :points="trail" fill="none" stroke="#0a5078" stroke-width="3" stroke-linejoin="round"/>
          <circle v-for="v in visible" :key="v.id" :cx="project(v.lon!,v.lat)[0]" :cy="project(v.lon!,v.lat)[1]" r="8" stroke="white" stroke-width="2" :fill="v.risks?'#ae321b':'#10608e'" style="cursor:pointer" @click="choose(v.id)"><title>{{v.vessel_no}}</title></circle>
          <g v-if="current" :transform="'translate('+project(current.lon,current.lat).join(' ')+')'">
            <circle r="14" fill="#fff" stroke="#064c80" stroke-width="2"/><path d="M0 -11L8 9L0 5L-8 9Z" fill="#064c80" :transform="'rotate('+(current.heading||0)+')'"/>
          </g>
        </svg>
        <span v-if="!current&&mapStatus!=='高德地图'">{{ship?'尚无采样点':'选择已出港航次查看船位'}}</span>
      </div>
      <div class="legend"><b v-for="(color,key) in colors" :key="key" :style="{color}">━ {{labels[key]}}</b></div>
      <div class="bar" v-if="points.length">
        <template v-if="replay">
          <ElButton :disabled="points.length<2" @click="playing=!playing">{{playing?'暂停':'播放'}}</ElButton>
          <ElSlider v-if="points.length>1" class="grow" v-model="index" :max="points.length-1" :disabled="points.length<2"/>
          <select v-model="speed"><option v-for="s in [1,2,4,8]" :key="s" :value="s">{{s}}×</option></select>
          <ElButton @click="choose(selected)">退出回放</ElButton>
        </template>
        <template v-else><span class="grow">{{points.length}} 个采样点</span><ElButton @click="playback()">航迹回放</ElButton></template>
      </div>
      <div class="bar" v-if="manage&&ship?.state==='AT_SEA'">
        <ElButton type="primary" @click="open('模拟路线')" :disabled="sim==='发送中'">模拟路线</ElButton>
        <span>{{sim}} {{sim?cursor+' 点':''}}</span>
        <template v-if="sim==='发送中'"><ElButton @click="stop('暂停中')">暂停</ElButton><ElButton @click="stop('断流')">断流</ElButton></template>
        <ElButton v-if="['暂停中','断流'].includes(sim)" @click="simulate(true)" :loading="busy">恢复</ElButton>
      </div>
    </article>
    <div class="side" v-if="ship&&info">
      <strong>{{ship.vessel_no}}</strong>
      <div>{{ship.voyage_no}} · {{labels[ship.state]}}</div>
      <div>出港 {{time(ship.departed_at)}}</div>
      <div>采样 {{time(current?.sampled_at)}}</div>
      <b v-if="!replay&&ship.state==='AT_SEA'&&stale" class="red">超过 {{info.minutes}} 分钟无新点</b>
      <template v-if="current">
        <div>经纬度 {{current.lon}}, {{current.lat}}</div>
        <div>航速 {{current.speed_kn??'—'}} 节　航向 {{current.heading??'—'}}°</div>
      </template>
      <strong>航次告警 · {{info.alerts.length}}</strong>
      <section v-for="a in info.alerts" :key="a.id">
        <b :class="{red:!a.recovered_at}">{{a.kind==='BAN'?'进入禁区':labels[a.kind]||a.kind}} · {{a.recovered_at?'已恢复':'未恢复'}}</b>
        <div>{{a.status==='CLOSED'?'已登记违规':labels[a.status]||a.status}} {{a.display_name}} · {{a.occurrences}} 次</div>
        <div>首发 {{time(a.first_at)}}</div><div>末次 {{time(a.last_at)}}</div>
        <div v-if="a.recovered_at">恢复 {{time(a.recovered_at)}}</div>
        <div v-if="a.finding">{{a.finding}}</div>
        <div v-if="a.evidence?.details">{{evidence(a.evidence.details)}}</div>
        <ElButton v-if="!replay&&ship.staff&&auth.user?.permissions.includes('emergency:manage')&&!['DISMISSED','CLOSED','RESOLVED'].includes(a.status)" link type="primary" @click="router.push({path:'/emergency',query:{alert:a.id}})">应急上报</ElButton>
        <ElButton v-if="manage&&auth.user?.permissions.includes('enforcement:manage')&&['CONFIRMED','CLOSED'].includes(a.status)" link type="primary" @click="router.push({path:'/enforcement',query:{alert:a.id}})">{{a.status==='CLOSED'?'查看违规':'登记违规'}}</ElButton>
        <ElButton v-if="a.evidence?.first" link type="primary" @click="locate(a)">定位首点</ElButton>
        <ElButton v-if="manage&&a.status==='OPEN'" link type="primary" @click="handle(a,'CLAIM')">认领</ElButton>
        <template v-if="manage&&a.status==='CLAIMED'&&String(a.handler_id)===auth.user?.id">
          <ElButton link type="primary" @click="handle(a,'CONFIRM')">确认</ElButton><ElButton link type="primary" @click="handle(a,'DISMISS')">误报</ElButton>
        </template>
      </section>
    </div>
    <div class="side" v-else>{{ship?'正在读取航迹…':'暂无航次详情'}}</div>
  </div>
  <ElDialog :model-value="!!dialog" @close="dialog=''" :title="dialog" width="510px">
    <div class="fields" v-if="dialog==='发布围栏'">
      <ElInput v-model="form.code" placeholder="公共编码（大写字母、数字、_、-）"/>
      <ElInput v-model="form.name" placeholder="围栏名称"/>
      <select v-model="form.kind"><option v-for="(_,key) in colors" :value="key" :key="key">{{labels[key]}}</option></select>
      <label>生效 <input type="datetime-local" v-model="form.start"> 留空即刻生效</label>
      <label>失效 <input type="datetime-local" v-model="form.end"> 留空长期有效</label>
      <span>输入 WGS84 坐标。港区编码须与管辖港一致。公共教学区域 · 同码发布将结束上一长期版本。{{form.kind==='COAST'?'海岸折线':'首尾闭合'}}，经度在前。</span>
      <div v-if="form.kind==='BAN'">WGS84 示例　<ElButton link type="primary" @click="shape=seaZone">近海禁区</ElButton><ElButton link type="primary" @click="shape=testZone">T06 测试区</ElButton></div>
      <ElInput type="textarea" v-model="shape" :rows="3"/>
      <ElButton type="primary" @click="publish" :loading="busy">发布公共围栏</ElButton>
    </div>
    <div class="fields" v-else>
      <span>按顺序发送经纬度，首点立即发送。模拟航速 8 节，航向 90°。采样将写入当前航次并参与预警。</span>
      <div>WGS84 示例　<ElButton link type="primary" @click="coords=seaRoute">近海航线</ElButton><ElButton link type="primary" @click="coords=testRoute">T06 边界测试（穿陆）</ElButton></div>
      <ElInput type="textarea" v-model="coords" :rows="4"/>
      <select v-model="rate"><option v-for="s in [1,2,5,10]" :value="s" :key="s">{{s}}× · 每 {{10/s}} 秒</option></select>
      <ElButton type="primary" @click="simulate()" :loading="busy">开始发送</ElButton>
    </div>
    <p class="red">{{issue}}</p>
  </ElDialog>
</section>
</template>
<style scoped>
.tracking{padding:18px 20px;font-size:14px;color:#1c394f;font-variant-numeric:tabular-nums}
.bar,.legend{display:flex;align-items:center;gap:12px;flex-wrap:wrap}
h2{font-size:22px;margin:0}
.grow{flex:1;color:#506679}
.panels{margin-top:16px;display:grid;grid-template-columns:210px minmax(0,1fr) 260px;gap:12px}
.side,article{background:white;border:1px solid #d8e4ec;border-radius:10px;min-width:0;padding:16px}
.side,.fields,article{display:flex;flex-direction:column;gap:12px}
.side{overflow:auto;max-height:calc(100vh - 155px);overflow-wrap:anywhere}
.side strong{font-size:16px}
.side section{border-top:1px solid #d5e2eb;padding-top:10px;line-height:1.8}
button:not(.el-button),select,input[type=datetime-local]{font:inherit;color:inherit;background:white;border:1px solid #bccdda;border-radius:6px;padding:7px;cursor:pointer}
button:not(.el-button){text-align:left;line-height:1.7}
button.chosen:not(.el-button){background:#e6f4ff;border-color:#1676b9}
.sea{position:relative;background-color:#e8f5fa;background-image:linear-gradient(#bddce766 1px,transparent 1px),linear-gradient(90deg,#bddce766 1px,transparent 1px);background-size:40px 40px;flex:1;min-height:325px}
.sea>svg{position:absolute;width:100%;height:100%;font-size:15px}
.sea>span{position:absolute;bottom:10px;left:12px;background:#ffffffdc;padding:6px}
.legend{justify-content:center;font-size:13px}
.red,[role=alert]{color:#ad3622}
@media(max-width:1130px){.panels{grid-template-columns:185px minmax(0,1fr)}.side:last-child{grid-column:1/-1}}
@media(max-width:740px){.panels{display:flex;flex-direction:column}}
</style>

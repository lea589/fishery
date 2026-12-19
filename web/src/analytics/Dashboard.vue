<script setup lang="ts">
import {computed,onMounted,ref,shallowRef} from 'vue'
import {ElButton,ElSelect,ElOption,ElDatePicker,ElDrawer,ElPagination,ElTag,ElMessage} from 'element-plus'
import {useSession} from '../session'
import {time} from '../system/access'
import Chart from './Chart.vue'
import {bars,ring,trend,labels,rate,textSummary,type Metric,type Summary,type Item} from './dashboard'
interface Options{ports:{id:string;name:string}[];types:string[];operations:string[];today:string}
const session=useSession()
const datesLabel=ref('')
const path='/dashboard'
const options=ref<Options>(),data=shallowRef<Summary>()
const port=ref(''),type=ref(''),operation=ref(''),dates=ref<string[]>([])
const loading=ref(false),error=ref(''),applied=ref(''),caption=ref('')
const mode=ref<'ports'|'operations'>('ports')
const metric=ref<Metric>('FLEET'),open=ref(false),busy=ref(false),problem=ref('')
const items=ref<Item[]>([]),total=ref(0),page=ref(1)
const groups=computed(()=>data.value?.[mode.value]||[])
const badges=computed(()=> (Object.keys(labels) as Metric[]).map(key=>{
  const c=data.value!.counts[key]
  const percent=key==='PASS'||key==='RESPONSE'
  const value=rate(c.passed,c.total)
  const notes={FLEET:'截止日在册',CERT:'含缺证 '+(data.value!.certificates.find(d=>d.name==='缺证')?.value||0)+' 项',
    PASS:!c.total?'暂无正式提交':'首次允许 '+c.passed+' / '+c.total,BOUNDARY:'影响 '+c.vessels+' 艘',OFFLINE:'影响 '+c.vessels+' 艘',
    RESPONSE:!c.total?'暂无到期工单':'按时 '+c.passed+' / '+c.total,VIOLATION:'已排除撤销'}
  return {key,label:labels[key],value:percent?(value===null?'暂无数据':value+'%'):c.total+(key==='FLEET'?' 艘':key==='CERT'?' 项':' 起'),note:notes[key]}
}))
async function query(reset=false){
  if(loading.value)return
  loading.value=true
  error.value=''
  try{
    if(!options.value||reset){
      options.value=await session.api<Options>(path+'/options')
      const today=options.value.today
      dates.value=[today.slice(0,8)+'01',today]
      port.value=type.value=operation.value=''
    }
    if(dates.value?.length!==2)throw Error('请选择完整的统计日期')
    const [start,end]=dates.value
    const params=new URLSearchParams({start,end,type:type.value,operation:operation.value})
    if(port.value)params.set('port',port.value)
    const scope=[options.value.ports.find(p=>p.id===port.value)?.name||'全部授权港',type.value||'全部船型',operation.value||'全部作业方式',start+' 至 '+end]
    data.value=await session.api<Summary>(path+'?'+params)
    params.set('cutoff',data.value.refresh)
    datesLabel.value=start+' 至 '+end
    applied.value=params.toString()
    caption.value=scope.join(' · ')
  }catch(e){error.value=(e as Error).message}
  finally{loading.value=false}
}
let request=0
async function detail(key:Metric,next=1){
  const seq=++request
  metric.value=key
  open.value=busy.value=true
  items.value=[];problem.value='';total.value=0
  try{
    const res=await session.api<{items:Item[];total:number}>(path+'?'+applied.value+'&metric='+key+'&page='+next)
    if(seq===request){items.value=res.items;total.value=res.total;page.value=next}
  }catch(e){if(seq===request)problem.value=(e as Error).message}
  finally{if(seq===request)busy.value=false}
}
const exporting=ref(false)
async function exportDetail(){
  exporting.value=true
  try{
    const filters=Object.fromEntries(new URLSearchParams(applied.value))
    await session.api('/exports',{...filters,kind:metric.value})
    ElMessage.success('已提交，请到「台账与报表」下载')
  }catch(e){ElMessage.error((e as Error).message)}
  finally{exporting.value=false}
}
onMounted(()=>query(true))
</script>
<template>
  <main class="fleet dashboard">
    <div class="iam-title">
      <h2>监管统计</h2>
      <div class="stamp"><ElTag v-if="data?.simulated" type="info">开发库 · 教学数据</ElTag>
        <span v-if="data">北京时间 {{time(data.refresh)}} 更新</span></div>
    </div>
    <form v-if="options" class="filters panel" @submit.prevent="query()">
      <ElSelect v-model="port" style="width:180px" clearable value-on-clear="" aria-label="监管港" placeholder="全部授权港">
        <ElOption v-for="p in options.ports" :key="p.id" :label="p.name" :value="p.id"/>
      </ElSelect>
      <ElSelect v-model="type" clearable value-on-clear="" aria-label="船型" placeholder="全部船型">
        <ElOption v-for="t in options.types" :key="t" :label="t" :value="t"/>
      </ElSelect>
      <ElSelect v-model="operation" clearable value-on-clear="" aria-label="作业方式" placeholder="全部作业方式">
        <ElOption v-for="o in options.operations" :key="o" :label="o" :value="o"/>
      </ElSelect>
      <ElDatePicker v-model="dates" type="daterange" :clearable="false" value-format="YYYY-MM-DD" range-separator="至" style="max-width:278px"/>
      <ElButton type="primary" native-type="submit" :loading="loading">查询</ElButton>
      <ElButton :disabled="loading" @click="query(true)">重置</ElButton>
    </form>
    <p v-if="error" role="alert">{{error}} <ElButton link type="primary" @click="query(true)">重新加载</ElButton></p>
    <template v-else-if="data">
      <div class="metrics panel">
        <button v-for="b in badges" :key="b.key" :disabled="loading" @click="detail(b.key)">
          <span>{{b.label}} ›</span><strong>{{b.value}}</strong><small>{{b.note}}</small>
        </button>
      </div>
      <div class="grid">
        <section class="panel">
          <div class="heading"><h3>在册船舶分布 <small>艘</small></h3>
            <div><ElButton link :type="mode==='ports'?'primary':'default'" @click="mode='ports'">按港口</ElButton>
              <ElButton link :type="mode==='operations'?'primary':'default'" @click="mode='operations'">按作业方式</ElButton></div>
          </div>
          <Chart v-if="groups.length" :option="bars(groups)" :summary="textSummary(groups)"/>
          <div v-else class="blank">暂无在册船舶</div>
        </section>
        <section class="panel">
          <div class="heading"><h3>证照到期分布 <small>项</small></h3><ElButton link type="primary" @click="detail('CERT')">查看明细</ElButton></div>
          <Chart v-if="data.certificates.length" :option="ring(data.certificates)" :summary="textSummary(data.certificates)"/>
          <div v-else class="blank">暂无证照统计对象</div>
        </section>
        <section class="panel">
          <div class="heading"><h3>月度趋势</h3><small>{{datesLabel}}</small></div>
          <Chart v-if="data.counts.PASS.total||data.counts.VIOLATION.total" :option="trend(data.months)" :summary="data.months.map(m=>m.month+' 违规'+m.violations+'起，首次允许'+m.passed+'/'+m.total).join('，')"/>
          <div v-else class="blank">所选区间暂无正式提交或违规记录</div>
        </section>
        <section class="panel">
          <div class="heading"><h3>违规高发时段 <small>起 · 北京时间</small></h3><ElButton link type="primary" @click="detail('VIOLATION')">查看明细</ElButton></div>
          <Chart v-if="data.hours.length" :option="bars(data.hours)" :summary="textSummary(data.hours)"/>
          <div v-else class="blank">所选区间暂无违规记录</div>
        </section>
        <section class="panel expiry">
          <div class="heading"><h3>集中到期日期 <small>截止日当天及未来 30 天，按数量降序</small></h3></div>
          <div v-if="data.dates.length" class="dates"><span v-for="d in data.dates" :key="d.name">{{d.name}}　<b>{{d.value}} 项</b></span></div>
          <p v-else class="muted">暂无即将到期的已核验证照</p>
        </section>
      </div>
      <p class="muted">统计范围　{{caption}}。明细按当前授权重新查询。</p>
    </template>
    <p v-else>正在加载统计数据…</p>
    <ElDrawer v-model="open" :title="labels[metric]+'明细'" size="min(94%,1000px)">
      <div class="heading"><p class="muted">{{caption}}</p>
        <ElButton v-if="session.user?.permissions.includes('report:export')" type="primary" plain :loading="exporting" :disabled="busy||!!problem" @click="exportDetail">导出全部明细</ElButton>
      </div>
      <p class="muted" v-if="metric==='CERT'">在册船舶核对登记、检验、捕捞许可，在船人员核对适任及保险。到期日当天至 7 天为紧急，8 至 30 天为临期。</p>
      <p class="muted" v-if="metric==='PASS'">每个航次只统计首次有效正式提交，排除预检、技术失败和补正。</p>
      <p class="muted" v-if="metric==='RESPONSE'">按上报时间筛选，仅统计已到首响期限的工单。</p>
      <p v-if="problem" role="alert">{{problem}}</p>
      <div v-else class="access-grid">
        <table class="iam-list">
          <thead><tr><th>记录 ID</th><th>船号 / 船名</th><th>监管港</th><th>作业方式</th><th>{{metric==='CERT'?'到期日':'统计时间'}}</th><th>对象 / 依据</th><th>结果</th></tr></thead>
          <tbody><tr v-for="(r,i) in items" :key="i"><td>{{r.id}}</td><td>{{r.number}}<br>{{r.name}}</td><td>{{r.port}}</td>
            <td>{{r.operation}}</td><td>{{r.date.replace('T',' ')}}</td><td>{{r.subject}}</td><td>{{r.result}}</td></tr></tbody>
        </table>
        <p v-if="!items.length" class="muted">{{busy?'正在加载…':'暂无符合条件的明细'}}</p>
        <footer v-if="total" class="iam-pager">共 {{total}} 条
          <ElPagination background size="small" layout="prev,pager,next" :total="total" :current-page="page" :page-size="10" @update:current-page="detail(metric,$event)"/>
        </footer>
      </div>
    </ElDrawer>
  </main>
</template>
<style scoped>
.stamp,.heading,.dates{display:flex;align-items:center;gap:12px}
.stamp,small,.muted{font-size:13px;color:var(--fish-muted);font-weight:400}
.panel{padding:16px 18px}
.metrics{display:grid;grid-template-columns:repeat(7,1fr);padding:14px 0}
.metrics button{display:grid;gap:8px;text-align:left;background:transparent;color:#354f69;border:none;border-left:1px solid var(--fish-line);cursor:pointer;padding:4px 16px;font-size:14px}
.metrics button:first-child{border:0}
.metrics button:hover{background:#f4f8ff;color:var(--fish-action)}
strong{font-size:21px;color:#12345a;line-height:28px;font-variant-numeric:tabular-nums}
.grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px;margin-top:16px}
.heading{justify-content:space-between;min-height:26px}
h3{margin:0;font-size:16px}
.blank{display:grid;place-items:center;height:212px;color:var(--fish-muted);font-size:14px}
.expiry{grid-column:1/-1}
.dates{flex-wrap:wrap;margin-top:14px}
.dates span{background:#f4f7fb;padding:8px 12px;border-radius:5px}
</style>

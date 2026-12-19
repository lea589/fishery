<script setup lang="ts">
import {computed,onMounted,onBeforeUnmount,ref} from 'vue'
import {ElButton,ElDialog,ElDrawer,ElInput,ElMessage,ElMessageBox,ElProgress,ElSelect,ElOption,ElTag} from 'element-plus'
import {Download,Plus,Search,Refresh,Document} from '@element-plus/icons-vue'
import {useSession} from '../session'
import Chart from '../analytics/Chart.vue'
import {methods,labels,download,summaryCsv,readDataset,type Row,type Detail,type Clause,type Metric} from './evaluation'

const session=useSession(),base='/evaluations'
const rows=ref<Row[]>([]),id=ref(0),detail=ref<Detail>(),busy=ref(false),loading=ref(false)
const current=computed(()=>rows.value.find(r=>r.id===id.value))
const running=computed(()=>rows.value.some(r=>r.status==='RUNNING'))
const report=computed(()=>detail.value?.report)
const show=ref(false),browse=ref(false),term=ref(''),area=ref('湛江市'),clauses=ref<Clause[]>([])
const template=JSON.stringify({title:'出航安全检索评测',region:'全国',questions:[
  {question:'出航前应检查哪些救生设备？',gold:[1]},{question:'如何办理与法规库无关的事项？',gold:[]}]},null,2)
const raw=ref(''),seq=ref(0),item=computed(()=>detail.value?.items[seq.value])
const reference=computed(()=>detail.value?.references?.[seq.value])
const benchmark=computed(()=>id.value<0)
const state:Record<string,string>={RUNNING:'运行中',DONE:'已完成',CANCELLED:'已停止',FAILED:'失败'}
const beijing=new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai',dateStyle:'short',timeStyle:'short'})
function created(value:string){
  // MySQL DATETIME is already Beijing wall time. JDBC timestamps may carry a UTC offset.
  if(/(Z|[+-]\d{2}:?\d{2})$/.test(value))return beijing.format(new Date(value))
  return value.replace('T',' ').slice(0,16)
}
const metrics=Object.keys(labels) as Metric[]
const option=computed(()=>({
  color:['#1765ab','#13867e','#d28b2d','#7659b3'],legend:{bottom:0},
  grid:{left:40,right:16,bottom:54,top:12},tooltip:{trigger:'axis',renderMode:'richText'},
  xAxis:{type:'category',data:Object.values(labels)},yAxis:{type:'value',min:0,max:1,interval:0.25},
  series:report.value?.summary.map(s=>({type:'bar',name:methods[s.method],barMaxWidth:26,data:metrics.map(m=>s.mean?+s.mean[m].toFixed(4):null)}))
}))
let timer:number|undefined,live=true,version=0
function error(e:unknown){if(e instanceof Error)ElMessage.error(e.message)}
async function select(key:number){
  const v=++version
  id.value=key;seq.value=0;detail.value=undefined
  if(!key||current.value?.status==='RUNNING'){loading.value=false;return}
  loading.value=true
  try{
    const data=await session.api<Detail>(base+'/'+key)
    if(v===version)detail.value=data
  }catch(e){error(e)}finally{if(v===version)loading.value=false}
}
let poll=0
async function refresh(key?:number){
  const ticket=++poll
  window.clearTimeout(timer)
  try{
    const data=await session.api<Row[]>(base)
    if(ticket!==poll||!live)return
    const before=current.value?.status
    rows.value=data
    const next=key??(current.value?id.value:rows.value[0]?.id??0)
    if(next!==id.value||before!==current.value?.status||!detail.value)await select(next)
  }catch(e){error(e)}
  finally{if(live&&ticket===poll&&running.value)timer=window.setTimeout(()=>refresh(),2000)}
}
onMounted(()=>refresh())
onBeforeUnmount(()=>{live=false;window.clearTimeout(timer)})
async function file(e:Event){
  const el=e.target as HTMLInputElement,f=el.files?.[0]
  if(!f)return
  el.value=''
  if(f.size>2*1024*1024){ElMessage.error('JSON 文件须小于 2 MB');return}
  raw.value=await f.text()
}
async function start(repeat=false){
  if(busy.value||running.value)return
  busy.value=true
  try{
    const dataset=repeat?detail.value?.dataset:readDataset(raw.value)
    if(!dataset)return
    const path=repeat?base+'/'+id.value+'/repeat':base
    await ElMessageBox.confirm('将检索 '+dataset.questions.length+' 道题。问题和候选法规可能发送至百炼并产生费用，请确认不含敏感内容。','运行四组评测',
      {confirmButtonText:'开始运行',cancelButtonText:'取消'})
    const key=await session.api<number>(path,repeat?{}:dataset)
    show.value=false;await refresh(key)
  }catch(e){error(e)}finally{busy.value=false}
}
async function stop(){
  const key=id.value
  try{
    await ElMessageBox.confirm('已发出的请求可能仍会计费，停止后不生成汇总。','停止评测',{confirmButtonText:'停止',cancelButtonText:'取消'})
    await session.api(base+'/'+key+'/cancel',{})
    await refresh(key)
  }catch(e){error(e)}
}
async function lookup(){
  browse.value=true;clauses.value=[]
  try{clauses.value=await session.api<Clause[]>(base+'/clauses?'+new URLSearchParams({region:area.value.trim()||'全国',term:term.value.trim()}))}
  catch(e){error(e)}
}
function edit(){
  raw.value=detail.value?JSON.stringify(detail.value.dataset,null,2):template
  show.value=true
}
</script>

<template>
<main class="evaluation">
  <div class="bar">
    <h2>检索评测</h2>
    <ElButton :icon="Search" @click="lookup">查询条款编号</ElButton>
    <ElButton type="primary" :icon="Plus" :disabled="running" @click="raw='';show=true">新建评测</ElButton>
  </div>
  <div class="workspace">
    <section class="panel history">
      <div class="bar"><h3>实验历史</h3><ElButton text :icon="Refresh" aria-label="刷新历史" @click="refresh()"/></div>
      <p v-if="!rows.length" class="hint">暂无实验记录</p>
      <button v-for="r in rows" :key="r.id" :class="{selected:id===r.id}" @click="select(r.id)">
        <strong>{{r.id<0?'正式实验':'#'+r.id}} · {{r.title}}</strong>
        <small>{{r.id<0?r.created_at.slice(0,10):created(r.created_at)}} · {{r.total}} 题</small>
        <span>{{state[r.status]}} · {{r.region}}</span>
      </button>
    </section>
    <section v-if="!current" class="panel empty">
      <Document class="icon"/>
      <h3>导入第一组评测问题</h3>
      <p>查询有效法规的父块编号，填写标准条款后导入 JSON。<br>同一组问题将对比 BM25、Dense、RRF 和 RRF + 重排。</p>
      <ElButton :icon="Download" @click="download('template.json',template)">下载模板</ElButton>
      <ElButton type="primary" @click="edit">编辑测试集</ElButton>
    </section>
    <section v-else class="panel result">
      <div class="bar"><h3>{{current.title}}</h3><ElTag>{{state[current.status]}}</ElTag>
        <ElButton v-if="current.status==='RUNNING'" @click="stop">停止评测</ElButton>
        <template v-else-if="detail">
          <ElButton :disabled="running" @click="edit">编辑副本</ElButton>
          <ElButton v-if="!benchmark" :disabled="running||busy" :icon="Refresh" @click="start(true)">同配置重跑</ElButton>
        </template>
      </div>
      <p v-if="benchmark" class="hint">只读快照 · 全国、广东省、湛江市 · {{current.total}} 题 · 编辑副本后可按当前语料重新评测</p>
      <p v-else class="hint">{{current.region}} · 已处理 {{current.completed}} / {{current.total}} 题</p>
      <ElProgress v-if="current.status==='RUNNING'" :percentage="Math.floor(current.completed*100/current.total)"/>
      <p v-if="loading">正在读取记录…</p>
      <p v-if="current.error_text" role="alert">{{current.error_text}}</p>
      <template v-if="detail">
        <details><summary>语料与检索配置</summary>
          <p>{{detail.config.day}} · {{benchmark?'映射后的平台版本编号':'版本编号'}} {{detail.config.versions.join('、')}} · {{detail.config.protocol}}</p>
          <p>{{detail.config.settings.collection}} · {{detail.config.settings.embedding}} · {{detail.config.settings.reranker}}</p>
          <p>各召回 {{detail.config.settings.depth}} 条 · RRF 常数 {{detail.config.settings.rrfK}} · 融合前 {{detail.config.settings.fused}} 条 · 截取前 {{detail.config.settings.limit}} 条再去重</p>
          <p>{{benchmark?'原始父块文件':'语料'}} SHA-256 {{detail.config.corpusHash}}</p><p>问题集 SHA-256 {{detail.config.datasetHash}}</p>
        </details>
        <div class="bar export"><h3>四组对照</h3>
          <ElButton v-if="report" size="small" :icon="Download" @click="summaryCsv(detail)">指标 CSV</ElButton>
          <ElButton size="small" :icon="Download" @click="download('evaluation-'+id+'.json',JSON.stringify(detail,null,2))">完整 JSON</ElButton>
        </div>
        <template v-if="report">
          <div class="stats">RRF 相对 Dense 的召回率差值
            <b>{{report.recallGainPoints===null?'暂无配对数据':report.recallGainPoints.toFixed(2)+' 个百分点'}}</b>
            （{{report.paired}} 题） · {{benchmark?'原实验记录':'整链'}}平均 {{report.averageMs.toFixed(1)}} ms，最长 {{report.maxMs}} ms
          </div>
          <Chart v-if="report.summary.some(s=>s.mean)" :option="option" summary="四种检索方案的四项指标，具体数值见表格"/>
          <div class="table"><table>
            <thead><tr><th>方案</th><th v-for="m in metrics" :key="m">{{labels[m]}}</th><th>有效题</th><th>失败题</th><th>空召回 / 无依据题</th></tr></thead>
            <tbody><tr v-for="s in report.summary" :key="s.method">
              <th>{{methods[s.method]}}</th><td v-for="m in metrics" :key="m">{{s.mean?.[m].toFixed(4)??'—'}}</td>
              <td>{{s.scored}}</td><td :class="{warn:s.failed}">{{s.failed}}</td><td>{{s.empty}} / {{s.negatives}}</td>
            </tr></tbody>
          </table></div>
          <p class="hint">按有依据且成功的题取平均。召回率衡量条款检索，不代表回答正确率。四组共用召回，{{benchmark?'时间不含预先计算的向量，未记录分路耗时。':'整链耗时包含重排。'}}</p>
        </template>
        <div v-if="item" class="review">
          <h3>逐题核对</h3>
          <ElSelect v-model="seq" filterable aria-label="选择题目">
            <ElOption v-for="(it,i) in detail.items" :key="i" :value="i" :label="(i+1)+' · '+it.input.question"/>
          </ElSelect>
          <p>{{item.input.question}}</p>
          <section v-if="reference" class="answer">
            <strong>参考答案</strong><p>{{reference.answer}}</p>
            <small>{{reference.source}}</small>
            <a v-for="(url,n) in reference.urls" :key="url" :href="url" target="_blank" rel="noopener noreferrer">官方原文 {{n+1}}</a>
          </section>
          <p class="hint">标准父块 {{item.input.gold.join('、')||'无依据'}} · {{item.millis.TOTAL}} ms
            <template v-if="!benchmark"> · BM25 {{item.millis.BM25}} ms · Dense {{item.millis.DENSE}} ms · 重排 {{item.millis.RERANK??'—'}} ms</template>
          </p>
          <details v-for="g in item.groups" :key="g.method">
            <summary>{{methods[g.method]}} · {{g.error?'失败 · '+g.error:'父块 '+(g.parents.join('、')||'无')}} {{g.score?' · Recall@5 '+g.score.recall.toFixed(4):''}}</summary>
            <div v-for="h in g.top" :key="h.child" class="entry">
              <b>{{h.position}}. {{h.title}} V{{h.revision}} · {{h.clause}}</b>
              <ElTag v-if="item.input.gold.includes(h.parent)" type="success" size="small">命中</ElTag>
              <small>子块 {{h.child}} → 父块 {{h.parent}} · 得分 {{h.score.toFixed(5)}}</small><p>{{h.excerpt}}</p>
            </div>
          </details>
        </div>
      </template>
    </section>
  </div>
  <ElDialog v-model="show" title="导入评测集" width="min(700px,95vw)">
    <p>每组 1 至 200 题。gold 填写有效父块编号，多个编号用逗号分隔，无依据题填 []。模板编号仅为示例。</p>
    <div class="bar imports">
      <input type="file" aria-label="选择 JSON 文件" accept=".json" @change="file">
      <ElButton text @click="download('template.json',template)">下载模板</ElButton>
      <ElButton text @click="lookup">查询条款编号</ElButton>
    </div>
    <ElInput v-model="raw" type="textarea" :rows="13" :placeholder="template"/>
    <template #footer><ElButton @click="show=false">取消</ElButton><ElButton type="primary" :loading="busy" :disabled="!raw.trim()" @click="start()">运行评测</ElButton></template>
  </ElDialog>
  <ElDrawer v-model="browse" title="有效父条款编号" size="min(540px,95vw)">
    <div class="bar"><ElInput v-model="area" placeholder="地区" style="width:100px"/><ElInput v-model="term" placeholder="法规名、条号、正文" style="flex:1" @keyup.enter="lookup"/><ElButton type="primary" @click="lookup">查询</ElButton></div>
    <p class="hint">含全国及所填地区，湛江市还含广东省。最多显示前 100 条。</p>
    <p v-if="!clauses.length">当前没有匹配的有效条款，请检查地区或入库状态。</p>
    <div v-for="c in clauses" :key="c.id" class="entry"><b>#{{c.id}} · {{c.title}} V{{c.revision}} · {{c.clause}}</b><p>{{c.excerpt}}</p></div>
  </ElDrawer>
</main>
</template>

<style scoped>
.evaluation{padding:20px 24px;color:#203954;font-size:14px;line-height:1.65}
h2{font-size:22px}h3{font-size:16px}
.bar{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.bar .el-button{margin-left:0}
.bar h2,.bar h3{margin-right:auto}
.workspace{display:grid;grid-template-columns:228px minmax(0,1fr);gap:16px;margin-top:16px;align-items:start}
.history{padding:12px;max-height:calc(100dvh - 160px);overflow:auto}
.history button:not(.el-button){display:block;background:white;text-align:left;width:100%;color:inherit;border:0;border-radius:6px;padding:12px;cursor:pointer;font:inherit;overflow-wrap:anywhere}
.history button.selected,.history button:hover{background:#eaf3fe;color:#115d9c}
small,.hint{display:block;color:#556e83;margin:6px 0 12px}
.history small{margin:3px 0}
.empty{text-align:center;padding:68px 20px}
.icon{width:44px;color:#246ab5}
.empty p{margin:8px 0 22px;color:#546d81}
.result{min-width:0;overflow-wrap:anywhere}
.export,.review h3,.imports{margin:18px 0 12px}
.stats{padding:10px;background:#edf7f6;color:#155859;margin-bottom:10px}
.table{overflow:auto}table{width:100%;border-collapse:collapse;text-align:right;white-space:nowrap;font-variant-numeric:tabular-nums;font-size:13px}
th,td{padding:9px;border-bottom:1px solid var(--fish-line)}
thead{background:#f2f6fb}th:first-child{text-align:left}
details,.entry{padding:10px 0;border-bottom:1px solid var(--fish-line);overflow-wrap:anywhere}
summary{cursor:pointer;color:#125c9f}
.entry p{white-space:pre-wrap}
.review p{margin-top:8px}
.answer{margin-top:12px;background:#f2f6fb;border-left:3px solid #1765ab;padding:12px 16px}
.answer a{margin-right:16px;color:#125c9f}
.warn,[role=alert]{color:#aa3f17;font-weight:bold}
@media(max-width:960px){.workspace{grid-template-columns:1fr}.history{max-height:180px}.evaluation{padding:12px}}
</style>

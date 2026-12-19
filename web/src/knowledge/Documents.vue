<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref,watch} from 'vue'
import {ElButton,ElDialog,ElDrawer,ElInput,ElMessage,ElOption,ElSelect,ElTag} from 'element-plus'
import {Search,Upload,Refresh,Document} from '@element-plus/icons-vue'
import {useSession} from '../session'
import Pager from '../system/Pager.vue'

interface Doc {
  id:number;next_revision:number;doc_code:string;title:string;revision:number;region:string;valid_from:string;valid_to:string|null
  file_name:string;sha256:string;stage:string|null;status:string;version:number;counts:string;error_text:string
  parents:number;children:number;config?:string
}
interface Block {id:number;clause:string;content:string;locator:string;metadata:string;strategy:string}
const auth=useSession(),base='/documents'
const docs=ref<Doc[]>([]),today=ref(''),busy=ref(false),loading=ref(false),error=ref('')
const query=ref(''),filter=ref(''),page=ref(1),size=ref(10)
const stages:Record<string,string>={QUEUE:'等待入库',EXTRACT:'提取原文',SPLIT:'条款切分',EMBED:'向量化',VERIFY:'索引校验',DONE:'已完成'}
const states=['生效中','待生效','已失效','处理中','入库失败','已停用']
function status(d:Doc){
  if(d.status==='FAILED')return '入库失败'
  if(d.status==='DISABLED')return '已停用'
  if(d.status!=='PUBLISHED')return '处理中'
  if(d.valid_from>today.value)return '待生效'
  return d.valid_to&&d.valid_to<=today.value?'已失效':'生效中'
}
const filtered=computed(()=>docs.value.filter(d=>(!filter.value||filter.value===status(d))&&
  [d.title,d.doc_code,d.region].some(s=>s.toLowerCase().includes(query.value.trim().toLowerCase()))))
const rows=computed(()=>filtered.value.slice((page.value-1)*size.value,page.value*size.value))
const current=ref<number>(),selected=computed(()=>docs.value.find(d=>d.id===current.value))
watch([query,filter,size],()=>page.value=1)
let timer:number|undefined,request=0
async function load(){
  clearTimeout(timer)
  const token=++request
  loading.value=true
  try{
    const result=await auth.api<{items:Doc[];today:string}>(base)
    if(token!==request)return
    const pending=selected.value?.status==='QUEUED'
    docs.value=result.items;today.value=result.today;error.value=''
    page.value=Math.min(page.value,Math.max(1,Math.ceil(filtered.value.length/size.value)))
    if(drawer.value&&pending&&selected.value&&(selected.value.status!=='QUEUED'||selected.value.parents!==parents.value.length))await preview(selected.value)
    if(docs.value.some(d=>d.status==='QUEUED'))timer=window.setTimeout(load,2500)
  }catch(e){error.value=(e as Error).message}
  finally{if(token===request)loading.value=false}
}
onMounted(load)
onUnmounted(()=>{request++;clearTimeout(timer)})
const upload=ref(false),file=ref<File>(),formError=ref(''),fixed=ref(false)
const form=ref({title:'',code:'',region:'全国',revision:1,start:'',end:''})
function open(d?:Doc){
  file.value=undefined;fixed.value=!!d;formError.value=''
  form.value={title:d?.title||'',code:d?.doc_code||'',region:d?.region||'全国',
    revision:d?.next_revision||1,start:today.value,end:''}
  upload.value=true
}
async function submit(){
  if(!file.value||file.value.size>30*1024*1024)return formError.value='请上传不超过 30 MB 的 PDF 或 DOCX'
  if(form.value.end&&form.value.end<=form.value.start)return formError.value='失效日必须晚于生效日'
  const data=new FormData()
  for(const [key,value] of Object.entries(form.value))if(value!=='')data.set(key,String(value))
  data.set('file',file.value)
  busy.value=true
  try{
    const id=await auth.api<number>(base,data)
    upload.value=false;query.value='';filter.value='';page.value=1
    await load()
    const d=docs.value.find(x=>x.id===id)
    if(d)await preview(d)
  }catch(e){formError.value=(e as Error).message}finally{busy.value=false}
}
const drawer=ref(false),parts=ref<Block[]>([]),comparison=ref<Block[]>([]),compareId=ref<number>(),focus=ref<number>()
const parents=computed(()=>parts.value.filter(p=>p.strategy==='CLAUSE'))
const children=computed(()=>parts.value.filter(p=>p.strategy==='CHILD'&&JSON.parse(p.metadata).parent===focus.value))
const parent=computed(()=>parents.value.find(p=>p.id===focus.value))
const others=computed(()=>docs.value.filter(d=>d.doc_code===selected.value?.doc_code&&d.id!==current.value&&d.parents))
const detailError=ref(''),reading=ref(false)
async function preview(d:Doc){
  current.value=d.id;parts.value=[];comparison.value=[];compareId.value=undefined;detailError.value=''
  drawer.value=true;reading.value=true
  try{
    const data=await auth.api<Block[]>(base+'/'+d.id)
    if(current.value===d.id){parts.value=data;focus.value=parents.value[0]?.id}
  }catch(e){detailError.value=(e as Error).message}finally{reading.value=false}
}
watch(compareId,async id=>{
  comparison.value=[]
  if(!id)return
  try{
    const result=await auth.api<Block[]>(base+'/'+id)
    if(compareId.value===id)comparison.value=result.filter(b=>b.strategy==='CLAUSE')
  }catch(e){detailError.value=(e as Error).message}
})
const confirm=ref(false),operation=ref(''),target=ref<Doc>()
const names:Record<string,string>={RETRY:'重试入库',DISABLE:'停用法规',DELETE:'删除版本'}
function ask(d:Doc,action:string){target.value=d;operation.value=action;confirm.value=true}
async function change(){
  const d=target.value!
  busy.value=true
  try{
    await auth.api(base+'/'+d.id,{version:d.version,action:operation.value})
    confirm.value=false;drawer.value=false;current.value=undefined;await load()
    ElMessage.success(names[operation.value]+'成功')
  }catch(e){ElMessage.error((e as Error).message)}finally{busy.value=false}
}
function origin(d:Doc){
  const info=JSON.parse(d.config||'{}')
  if(info.split==='HYT-R1')return info as {source:string;scope:string;snapshotStart:boolean}
}
function progress(d:Doc){
  const count=JSON.parse(d.counts||'{}')
  return (stages[d.stage||'']||'')+(count.total?' · '+count.done+'/'+count.total:'')
}
</script>

<template>
<main class="library">
  <header><h2>法规知识库</h2><span>共 {{docs.length}} 个版本</span>
    <ElButton :icon="Refresh" :loading="loading" @click="load">刷新</ElButton>
    <ElButton type="primary" :icon="Upload" @click="open()">上传法规</ElButton>
  </header>
  <p v-if="error" role="alert">{{error}}</p>
  <section class="box">
    <div class="controls">
      <ElInput v-model="query" clearable :prefix-icon="Search" placeholder="搜索法规名称、文号或地区" aria-label="搜索法规" style="width:300px"/>
      <ElSelect v-model="filter" clearable placeholder="全部状态" aria-label="法规状态" style="width:150px">
        <ElOption v-for="s in states" :key="s" :label="s" :value="s"/>
      </ElSelect>
      <span class="note">按北京时间判断有效期 · {{today}}</span>
    </div>
    <div class="scroll"><table>
      <thead><tr><th>法规名称 / 文号</th><th>版本</th><th>地区</th><th>生效日 / 失效日</th><th>父块 / 子块</th><th>状态</th><th>操作</th></tr></thead>
      <tbody><tr v-for="d in rows" :key="d.id">
        <td><button class="title" @click="preview(d)">{{d.title}}</button><small>{{d.doc_code}}</small></td>
        <td>V{{d.revision}}</td><td>{{d.region}}</td>
        <td>{{d.valid_from}}<small v-if="origin(d)?.snapshotStart">快照起点</small><small>{{d.valid_to||(origin(d)?'未标注截止日':'长期有效')}}</small></td>
        <td>{{d.parents}} / {{d.children}}</td>
        <td><ElTag :type="status(d)==='生效中'?'success':d.status==='FAILED'?'danger':d.status==='QUEUED'?'primary':'info'">{{status(d)}}</ElTag>
          <small v-if="d.status==='QUEUED'">{{progress(d)}}</small></td>
        <td><ElButton link type="primary" @click="preview(d)">详情</ElButton>
          <template v-if="d.stage">
            <ElButton v-if="d.status!=='QUEUED'" link type="primary" @click="open(d)">新版本</ElButton>
            <ElButton v-if="d.status==='FAILED'" link type="primary" @click="ask(d,'RETRY')">重试</ElButton>
            <ElButton v-if="d.status==='PUBLISHED'" link type="danger" @click="ask(d,'DISABLE')">停用</ElButton>
            <ElButton v-if="['FAILED','DISABLED'].includes(d.status)" link type="danger" @click="ask(d,'DELETE')">删除</ElButton>
          </template>
        </td>
      </tr></tbody>
    </table></div>
    <div class="empty" v-if="!rows.length">{{loading?'加载中…':'暂无匹配的法规版本'}}</div>
    <Pager :total="filtered.length" :page="page" :size="size" :loading="loading" @page="page=$event" @resize="size=$event"/>
  </section>
  <ElDialog v-model="upload" :title="fixed?'上传新版本':'上传法规'" width="560px" destroy-on-close :close-on-click-modal="false">
    <form class="fields" @submit.prevent="submit">
      <label class="wide">法规名称<input v-model.trim="form.title" maxlength="200" required></label>
      <label>文号<input v-model.trim="form.code" :readonly="fixed" maxlength="64" required></label>
      <label>适用地区<input v-model.trim="form.region" :readonly="fixed" maxlength="48" required></label>
      <label>版本号<input v-model.number="form.revision" type="number" min="1" max="2147483647" required></label>
      <label>生效日<input v-model="form.start" type="date" required></label>
      <label>失效日（可选）<input v-model="form.end" type="date"></label>
      <label class="wide">法规原件 · PDF 或 DOCX，最大 30 MB<input type="file" accept=".pdf,.docx" required @change="file=($event.target as HTMLInputElement).files?.[0]"></label>
      <div class="wide notice">仅上传可公开的法规。原件将发送至 MinerU，条款将发送至阿里云百炼。索引校验通过后自动发布，新版生效时旧版失效。</div>
      <p class="wide" v-if="formError" role="alert">{{formError}}</p>
      <div class="wide actions"><ElButton @click="upload=false">取消</ElButton><ElButton native-type="submit" :loading="busy" type="primary">开始入库</ElButton></div>
    </form>
  </ElDialog>
  <ElDrawer v-model="drawer" size="min(920px, 95vw)" title="法规版本详情" @closed="current=undefined">
    <article v-if="selected" class="detail">
      <header><h3>{{selected.title}} · V{{selected.revision}}</h3><ElTag>{{status(selected)}}</ElTag>
        <a v-if="selected.stage" :href="'/api/v1/documents/'+selected.id+'/file'" target="_blank" rel="noopener">{{selected.file_name.toLowerCase().endsWith('.pdf')?'预览 PDF':'下载原件'}}</a>
      </header>
      <small>{{selected.doc_code}} · {{selected.region}} · {{origin(selected)?.snapshotStart?'快照起点':'生效日'}} {{selected.valid_from}} · {{selected.valid_to||'未标注截止日'}}</small>
      <p v-if="origin(selected)">正式法规 R1 · {{origin(selected)?.scope}} ·
        <a :href="origin(selected)?.source" target="_blank" rel="noopener noreferrer">查看官方原文</a>
      </p>
      <div v-if="selected.stage" class="notice">{{selected.file_name}} · {{progress(selected)}}<small>SHA-256 {{selected.sha256}}</small></div>
      <div v-else class="notice">系统内置教学条款，保留原规则绑定，仅供查阅。</div>
      <p role="alert" v-if="detailError||selected.error_text">{{detailError||selected.error_text}}
        <ElButton v-if="selected.status==='FAILED'" type="primary" link @click="ask(selected,'RETRY')">重试入库</ElButton>
      </p>
      <div class="controls"><h3>条款预览</h3><span>{{parents.length}} 个父块 · {{selected.children}} 个子块</span>
        <ElSelect v-if="others.length" v-model="compareId" clearable placeholder="选择对比版本" style="width:180px;margin-left:auto">
          <ElOption v-for="d in others" :key="d.id" :value="d.id" :label="'对比 V'+d.revision"/>
        </ElSelect>
      </div>
      <div v-if="reading||!parents.length" class="empty">{{reading?'正在读取…':'暂未生成条款'}}</div>
      <div v-else-if="compareId" class="compare">
        <section v-for="(list,i) in [parents,comparison]" :key="i"><h4>V{{i?others.find(d=>d.id===compareId)?.revision:selected.revision}}</h4>
          <div v-for="b in list" :key="b.id" class="quote" :class="{changed:!(i?parents:comparison).some(x=>x.content===b.content)}"><b>{{b.clause}}</b><p>{{b.content}}</p></div>
        </section>
      </div>
      <div class="split" v-else-if="parent">
        <nav><button v-for="b in parents" :key="b.id" :class="{active:b.id===focus}" @click="focus=b.id"><Document/>{{b.clause}}</button></nav>
        <section><b>{{parent.clause}}</b><small v-if="selected.stage">清洗文本 · 第 {{JSON.parse(parent.locator).paragraph}} 段</small>
          <p>{{parent.content}}</p>
          <div class="quote" v-for="(c,i) in children" :key="c.id"><small>子块 {{i+1}} · {{c.content.length}} 字</small>{{c.content}}</div>
        </section>
      </div>
    </article>
  </ElDrawer>
  <ElDialog v-model="confirm" :title="names[operation]" width="440px">
    <p>{{target?.title}} · V{{target?.revision}}</p>
    <p>{{operation==='DISABLE'?'停用后不再作为当前依据，旧版不会自动恢复。':operation==='DELETE'?'此版本将从列表移除，版本号仍保留。已被引用的版本不能删除。':'已有分块将复用，未完成的在线处理可能再次产生费用。'}}</p>
    <template #footer><ElButton @click="confirm=false">取消</ElButton><ElButton :loading="busy" :type="operation==='RETRY'?'primary':'danger'" @click="change">确认{{names[operation]}}</ElButton></template>
  </ElDialog>
</main>
</template>
<style scoped>
.library{padding:20px;min-width:0}.library :deep(.iam-pager){padding:14px 18px;margin:0}.library,.detail,.fields{font-size:14px;color:#213c54;line-height:1.65}
header,.controls{display:flex;align-items:center;gap:12px;flex-wrap:wrap}
header{margin-bottom:18px;background:transparent;border:0;height:auto;padding:0}h2,h3,h4{margin:0}h2{font-size:22px}h3{font-size:17px}
header span,.controls span,.note,small{color:#526a80}header span{margin-right:auto}
header .el-button+.el-button{margin-left:0}
.box{background:white;border:1px solid #dce6ee;border-radius:10px;overflow:hidden}
.controls{padding:18px}.note{margin-left:auto;font-size:13px}
.scroll{overflow:auto}table{border-collapse:collapse;min-width:880px;width:100%;text-align:left;font-variant-numeric:tabular-nums}
th,td{border-bottom:1px solid #e3ebf1;padding:15px 14px;overflow-wrap:anywhere}
th{color:#455e73;background:#f3f7fa;font-size:13px;padding-block:11px}
td:first-child{width:26%}td:last-child{white-space:nowrap;width:200px}td:nth-child(3){max-width:115px}
tr:hover{background:#f8fbff}small{display:block;font-size:12px;margin-top:3px}
button.title,nav button{font:inherit;border:0;background:none;padding:0;text-align:left;cursor:pointer;color:#125d96}
.title:hover,a:hover{text-decoration:underline}a{color:#126da9}.empty{text-align:center;padding:48px;color:#64798a}
.fields,.split,.compare{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px}
.wide{grid-column:1/-1}.actions{text-align:right}
.fields input{box-sizing:border-box;display:block;width:100%;margin-top:6px;padding:8px;border:1px solid #bdccda;border-radius:5px;color:#243e55;background:white;font:inherit}
.fields input:read-only:not([type=file]):not([type=date]){background:#f5f8fb}
.notice,[role=alert],.quote{padding:12px 16px;background:#f0f6fc;border-radius:6px;overflow-wrap:anywhere}
[role=alert]{background:#fff1ee;color:#a13024}
.detail{overflow-wrap:anywhere}.detail .notice,.quote{margin-top:14px}.detail .controls{padding:20px 0}
.split{grid-template-columns:minmax(140px,26%) 1fr}.split nav{overflow:auto;max-height:55vh}
nav button{display:flex;gap:6px;align-items:center;color:#415d75;width:100%;padding:10px 8px;border-radius:4px}
nav svg{width:16px;flex-shrink:0}nav button.active,nav button:hover{background:#e6f2fd;color:#0a639f}
.detail p,.quote{white-space:pre-wrap}.changed{background:#fff6df}
@media(max-width:700px){.split,.compare,.fields{grid-template-columns:1fr}.split nav{max-height:140px}.note{display:none}}
</style>

<script setup lang="ts">
import {ref,computed,nextTick,onMounted,onBeforeUnmount,watch} from 'vue'
import {ElButton,ElInput,ElMessage,ElMessageBox,ElIcon,ElSelect,ElOption} from 'element-plus'
import {Plus,Search,Position,Edit,Delete,Reading,CopyDocument,Refresh,Location} from '@element-plus/icons-vue'
import MarkdownIt from 'markdown-it'
import {useSession} from '../session'
import {streamChat,type Turn,type Boat,type Scope} from './chatStream'

interface Session {id:number;title:string}
const auth=useSession(),base='/chat/sessions'
const md=new MarkdownIt({html:false,breaks:true}).disable(['image','link','autolink'])
const sessions=ref<Session[]>([]),turns=ref<Turn[]>([]),current=ref(0)
const boats=ref<Boat[]>([]),vessel=ref<number>()
async function choices(){
  boats.value=await auth.api<Boat[]>('/chat/vessels')
  if(!boats.value.some(b=>b.id===vessel.value))vessel.value=undefined
}
const search=ref(''),draft=ref(''),region=ref('auto'),busy=ref(false),loading=ref(false)
const automatic=ref<Scope>()
watch(vessel,async(id,_,cleanup)=>{
  let current=true
  cleanup(()=>{current=false})
  automatic.value=undefined
  try{
    const scope=await auth.api<Scope>('/chat/region'+(id?'?vessel='+id:''))
    if(current)automatic.value=scope
  }catch(e){if(current)report(e)}
},{immediate:true})
const manual=computed(()=>region.value==='auto'?'':region.value)
function coverage(area:string){
  return area==='湛江市'?'湛江市、广东省及全国':area==='广东省'?'广东省及全国':area
}
function official(locator?:string){
  try{
    const url=new URL(JSON.parse(locator||'{}').source)
    return url.protocol==='https:'&&url.hostname.endsWith('.gov.cn')?url.href:undefined
  }catch{return undefined}
}
const log=ref<HTMLElement>(),examples=['出航前应检查哪些救生设备？','办理渔业捕捞许可证需要哪些材料？','休渔期间有哪些限制？']
const filtered=computed(()=>sessions.value.filter(s=>s.title.includes(search.value.trim())))
const title=computed(()=>sessions.value.find(s=>s.id===current.value)?.title||'新会话')
const last=computed(()=>turns.value.at(-1))
const running=computed(()=>last.value?.status==='RUNNING')
const stopping=ref(false)
const locked=computed(()=>loading.value||busy.value||stopping.value)
let controller:AbortController|undefined,disposed=false
function report(e:unknown){if(e instanceof Error&&!disposed)ElMessage.error(e.message)}
async function scroll(){await nextTick();if(log.value)log.value.scrollTop=log.value.scrollHeight}
async function refresh(){sessions.value=await auth.api<Session[]>(base)}
async function open(id:number){
  loading.value=true
  try{
    turns.value=id?await auth.api<Turn[]>(base+'/'+id):[]
    current.value=id
    vessel.value=undefined
    draft.value=''
    region.value=last.value?.scope?.manual||'auto'
    await choices()
    scroll()
  }catch(e){report(e)}finally{loading.value=false}
}
async function manage(remove:boolean){
  const id=current.value
  try{
    if(remove){
      await ElMessageBox.confirm('会话及其全部问答记录将被删除，无法恢复。','删除会话',{confirmButtonText:'删除会话',cancelButtonText:'取消',type:'warning'})
      await auth.api(base+'/'+id+'/delete',{})
      await open(0)
    }else{
      const {value}=await ElMessageBox.prompt('会话标题','重命名',{inputValue:title.value,confirmButtonText:'保存',cancelButtonText:'取消',
        inputValidator:v=>!!v?.trim()&&v.trim().length<=128||'请输入 1 至 128 字'})
      await auth.api(base+'/'+id+'/rename',{title:value})
    }
    await refresh()
  }catch(e){report(e)}
}
async function send(again?:Turn){
  const question=again?.question||draft.value.trim()
  if(!question||locked.value||running.value)return
  busy.value=true
  controller=new AbortController()
  const original=draft.value
  let pending:Turn|undefined
  try{
    if(!current.value)current.value=await auth.api<number>(base,{})
    const csrf=await auth.api<{token:string}>('/csrf')
    const area=again?.region||manual.value||automatic.value?.region||'识别中'
    turns.value.push({id:0,question,answer:'',region:area,status:'RUNNING',sources:[],notice:''})
    if(!again)draft.value=''
    scroll()
    pending=last.value!
    await streamChat({sessionId:current.value,question,region:manual.value,regenerate:again?.id,vessel:again?undefined:vessel.value},csrf.token,controller.signal,pending,scroll)
    vessel.value=undefined
    if(last.value?.choose)await choices()
  }catch(e){
    const failed=pending?.id
    if(!failed&&!again)draft.value=original
    if(current.value)try{turns.value=await auth.api<Turn[]>(base+'/'+current.value)}catch(err){report(err)}
    // The SSE connection may finish before the stop request returns.
    const stopped=failed&&last.value?.id===failed&&last.value.status==='STOPPED'
    if(!controller?.signal.aborted&&!stopped)report(e)
  }finally{
    controller=undefined
    busy.value=false
    await refresh().catch(report)
    scroll()
  }
}
function enter(e:Event){if(e instanceof KeyboardEvent&&!e.isComposing){e.preventDefault();void send()}}
async function stop(){
  if(!running.value||!last.value?.id||stopping.value)return
  const request=controller,session=current.value,turn=last.value.id
  stopping.value=true
  try{
    await auth.api(base+'/'+session+'/stop/'+turn,{})
    request?.abort()
    if(!request&&!disposed)await open(session)
  }catch(e){
    if(!request&&!disposed)await open(session)
    if(last.value?.status==='RUNNING')report(e)
  }finally{stopping.value=false}
}
async function copy(turn:Turn){
  const facts=turn.facts
  const answer=facts?[turn.answer,facts.number+' · '+facts.name+' '+facts.checked,
    ...facts.sections.flatMap(s=>[s.label,...s.lines])].join('\n'):turn.answer
  try{await navigator.clipboard.writeText(answer);ElMessage.success('回答已复制')}catch{ElMessage.warning('请选中回答手动复制')}
}
onMounted(()=>Promise.all([refresh(),choices()]).catch(report))
onBeforeUnmount(()=>{disposed=true;if(busy.value&&last.value?.id)void stop();controller?.abort()})
</script>

<template>
<div class="chat">
  <section class="history">
    <ElButton type="primary" :icon="Plus" :disabled="locked" @click="open(0)">新建会话</ElButton>
    <ElInput v-model="search" :prefix-icon="Search" placeholder="搜索会话标题" clearable/>
    <div class="items">
      <button v-for="s in filtered" :key="s.id" :class="{active:current===s.id}" :disabled="locked" :title="s.title" @click="open(s.id)">{{s.title}}</button>
      <small v-if="!filtered.length">{{search?'未找到匹配的会话':'暂无历史会话'}}</small>
    </div>
  </section>
  <section class="dialog">
    <div class="bar">
      <strong>{{title}}</strong>
      <template v-if="current">
        <ElButton text :icon="Edit" :disabled="locked" @click="manage(false)">重命名</ElButton>
        <ElButton text :icon="Delete" :disabled="locked||running" @click="manage(true)">删除</ElButton>
      </template>
    </div>
    <div ref="log" class="log" aria-live="polite">
      <div v-if="!turns.length" class="welcome">
        <ElIcon :size="36"><Reading/></ElIcon>
        <h2>法规问答</h2>
        <p>查询生效法规，或选择授权船舶核对业务记录。</p>
        <button v-if="boats.length" @click="draft='这艘船哪些证照快到期？'">这艘船哪些证照快到期？</button>
        <button v-for="q in examples" :key="q" @click="draft=q">{{q}}</button>
      </div>
      <article v-for="(t,i) in turns" :key="i">
        <div class="question">{{t.question}}</div>
        <small>法规助手 · {{t.scope?.warning?t.region+'（未覆盖）':coverage(t.region)}}{{t.scope?.source?' · '+t.scope.source:''}}</small>
        <div v-if="t.answer" class="markdown" v-html="md.render(t.answer)"></div>
        <p v-if="t.status!=='DONE'" class="notice">{{t.status==='RUNNING'?'正在检索与核验…':t.status==='STOPPED'?'已停止 · 回答未完成':'生成失败 · 回答未完成'}}</p>
        <p v-if="t.notice" class="notice">{{t.notice}}</p>
        <div v-if="t.choose&&i===turns.length-1" class="pick">
          <ElButton v-for="b in boats" :key="b.id" :disabled="locked"
            @click="vessel=b.id;draft=t.question;send()">{{b.number}} · {{b.name}}</ElButton>
        </div>
        <div v-if="t.facts" class="facts">
          <strong>{{t.facts.number}} · {{t.facts.name}}</strong>
          <small>查询时间 {{t.facts.checked}}（北京时间）</small>
          <section v-for="part in t.facts.sections" :key="part.topic">
            <b>{{part.label}}</b>
            <p v-for="(line,n) in part.lines" :key="n">{{line}}</p>
          </section>
        </div>
        <details v-for="(s,n) in t.sources" :key="n">
          <summary>[{{n+1}}] {{s.title}} · {{s.clause}} · 第 {{s.revision}} 版</summary>
          <small>{{s.code}} · {{s.region}} · 回答时的原文
            <a v-if="official(s.parentLocator)" :href="official(s.parentLocator)" target="_blank" rel="noopener noreferrer">查看官方原文</a>
          </small>
          <p>{{s.text}}</p>
        </details>
        <ElButton v-if="t.answer" text size="small" :icon="CopyDocument" @click="copy(t)">复制</ElButton>
        <ElButton v-if="i===turns.length-1&&!running" text size="small" :icon="Refresh" :disabled="locked" @click="send(t)">重新生成</ElButton>
      </article>
    </div>
    <div class="compose">
      <ElInput v-model="draft" type="textarea" :rows="3" resize="none" maxlength="2000" show-word-limit :disabled="locked||running"
        placeholder="输入法规或船舶问题，Enter 发送，Shift + Enter 换行" @keydown.enter.exact="enter"/>
      <div class="tools">
        <ElSelect v-model="region" class="area" aria-label="适用地区" :disabled="locked||running">
          <template #prefix><ElIcon><Location/></ElIcon></template>
          <ElOption value="auto" :label="automatic?'自动 · '+automatic.region:'自动识别'"/>
          <ElOption value="湛江市" label="湛江市（含省、全国）"/>
          <ElOption value="广东省" label="广东省（含全国）"/>
          <ElOption value="全国"/>
        </ElSelect>
        <ElSelect v-if="boats.length" v-model="vessel" clearable filterable aria-label="选择船舶" placeholder="关联渔船（可选）" :disabled="locked||running" @visible-change="v=>{if(v)choices().catch(report)}">
          <ElOption v-for="b in boats" :key="b.id" :value="b.id" :label="b.number+' · '+b.name"/>
        </ElSelect>
        <ElButton v-if="running" :disabled="!last?.id||loading" :loading="stopping" @click="stop">停止生成</ElButton>
        <ElButton v-else type="primary" :icon="Position" :disabled="locked||!draft.trim()" @click="send()">发送</ElButton>
      </div>
      <small>{{manual?'手动选择':automatic?.source||'自动识别'}} · {{coverage(manual||automatic?.region||'识别中')}}。优先按问题中指定的地区查询。业务查询只读，请勿输入个人信息。预检与法规咨询不能替代审批。</small>
    </div>
  </section>
</div>
</template>

<style scoped>
.chat{display:grid;grid-template-columns:224px minmax(0,1fr);margin:20px;height:calc(100dvh - 106px);min-height:480px;background:white;border:1px solid var(--fish-line);border-radius:10px;overflow:hidden;font-size:14px}
.history,.dialog{display:flex;flex-direction:column;min-height:0;min-width:0}
.history{padding:16px;background:#f7fafc;border-right:1px solid var(--fish-line);gap:14px}
.items,.log{overflow:auto}
button:not(.el-button){background:transparent;border:0;color:#24435e;font:inherit;cursor:pointer;text-align:left;padding:12px;border-radius:6px;width:100%}
.items button,.bar strong{white-space:nowrap;text-overflow:ellipsis;overflow:hidden}
button.active,button:not(.el-button):hover{background:#e3efff;color:#155eae}
.bar,.tools{display:flex;align-items:center}
.bar{border-bottom:1px solid var(--fish-line);padding:12px 20px;min-height:57px}
.bar strong{margin-right:auto;font-size:16px}
.log{flex:1;padding:20px clamp(16px,6%,72px)}
.welcome{max-width:460px;margin:6vh auto 0;color:#155eae}
.welcome h2{margin:12px 0;color:#123153}
.welcome p,small{color:var(--fish-muted);line-height:1.6}
.welcome button{border:1px solid var(--fish-line);margin-top:12px}
article{margin-bottom:24px;line-height:1.8;overflow-wrap:anywhere}
.question,details p{white-space:pre-wrap}
.question{background:#e9f3ff;color:#123153;border-radius:10px 10px 0 10px;margin:0 0 18px auto;padding:10px 16px;width:fit-content;max-width:85%}
.markdown{overflow:auto;margin:6px 0}
.markdown :deep(table){border-collapse:collapse}
.markdown :deep(td),.markdown :deep(th){border:1px solid var(--fish-line);padding:6px}
details{background:#f5f9fc;padding:8px 12px;margin:6px 0;border-radius:6px}
summary{cursor:pointer;color:#155eae}
.notice{color:#935312}
.compose{padding:12px 20px;border-top:1px solid var(--fish-line)}
.tools,.pick{gap:8px;margin:9px 0;flex-wrap:wrap}
.pick{display:flex;max-height:170px;overflow:auto}
.pick .el-button{margin:0}
.tools .el-input{width:140px}
.tools .el-select{width:220px}
.tools .area{width:190px}
.tools .el-button{margin-left:auto}
.facts{border-left:3px solid #168279;background:#f3f9f9;padding:12px 16px;margin:10px 0;color:#173750}
.facts small{display:block}
.facts section{border-top:1px solid #d5e7e7;margin-top:8px;padding-top:8px}
.facts p{white-space:pre-wrap}
@media(max-width:840px){
.chat{grid-template-columns:1fr;grid-template-rows:auto minmax(0,1fr);margin:6px;height:calc(100dvh - 72px)}
.history{display:grid;grid-template-columns:auto minmax(0,1fr);gap:6px;padding:8px}
.items{grid-column:1/-1;display:flex}
.items button{max-width:160px;flex-shrink:0}
.bar,.compose{padding:8px}
.tools .el-input{width:100px}
.welcome{margin:0}
}
</style>

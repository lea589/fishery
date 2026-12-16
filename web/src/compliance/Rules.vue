<script setup lang="ts">
import {computed,onMounted,ref,watch} from 'vue'
import {ElButton,ElInput,ElSelect,ElOption,ElDrawer,ElDatePicker,ElTag,ElMessage,ElInputNumber,ElMessageBox} from 'element-plus'
import {Refresh,Search,Plus} from '@element-plus/icons-vue'
import Pager from '../system/Pager.vue'
import {useSession} from '../session'
import Preview from './Preview.vue'
import {type Options,type Rule,type Hit,labels,ops,tone} from './types'

const auth=useSession(),can=(action:string)=>auth.user?.permissions.includes('rule:'+action)
const data=ref<Options>(),loading=ref(false),error=ref(''),preview=ref(false)
const query=ref(''),status=ref(''),type=ref(''),page=ref(1),size=ref(10)
const current=ref<Rule>(),open=ref(false),edit=ref(false),issue=ref(''),busy=ref(false),trials=ref<Hit[]>([])
const filtered=computed(()=>data.value?.rules.filter(r=>
  (!status.value||r.status===status.value)&&(!type.value||!r.conditions.types.length||r.conditions.types.includes(type.value))&&
  (/^v[0-9]+$/i.test(query.value.trim())?r.revision===Number(query.value.trim().slice(1)):
    (r.code+' '+r.name).toLowerCase().includes(query.value.trim().toLowerCase())))||[])
const rows=computed(()=>filtered.value.slice((page.value-1)*size.value,page.value*size.value))
watch([query,status,type,size],()=>page.value=1)
watch(current,()=>{trials.value=[];issue.value=''},{deep:true})
const field=(key:string)=>data.value?.fields.find(f=>f.code===key)
const clause=computed(()=>data.value?.clauses.find(c=>c.id===current.value?.chunk))
async function init(){
  loading.value=true;error.value=''
  try{data.value=await auth.api<Options>('/rules');page.value=1}
  catch(e){error.value=(e as Error).message;data.value=undefined}
  finally{loading.value=false}
}
function show(r?:Rule,mode='view'){
  const d=data.value!
  current.value=r?JSON.parse(JSON.stringify(r)):{
    id:0,code:'',name:'',priority:50,decision:'LIMIT',guidance:'',version:0,revision:0,status:'DRAFT',
    conditions:{types:[],logic:'ANY',terms:[{field:'inspection',op:'LT',threshold:1}],entry:'证照台账'},
    chunk:d.clauses[0]?.id,clause:'',content:'',start:d.today,end:null}
  if(mode==='copy')Object.assign(current.value!,{id:0,revision:0,version:0,status:'DRAFT',start:d.today,end:null})
  edit.value=mode!=='view';open.value=true;trials.value=[];issue.value=''
}
async function submit(action:string){
  const r=current.value!
  const input=JSON.parse(JSON.stringify(r))
  let reason=''
  if(['disable','publish'].includes(action)){
    try{
      const title=action==='publish'?'发布':'停用'
      const res=await ElMessageBox.prompt(title+'后将影响后续预检，请填写原因',title+' '+r.code+' V'+r.revision,
        {inputPattern:/\S/,inputErrorMessage:'请填写操作原因',confirmButtonText:'确认'+title,cancelButtonText:'取消'})
      reason=res.value
    }catch{return}
  }
  busy.value=true;issue.value=''
  try{
    if(action==='trial'){trials.value=await auth.api<Hit[]>('/rules/trial',input);return}
    if(action==='draft')await auth.api('/rules/draft',input)
    else await auth.api('/rules/'+r.id+'/'+action,{version:r.version,reason})
    ElMessage.success(action==='draft'?'草稿已保存':action==='publish'?'规则已发布':'规则已停用')
    open.value=false;await init()
  }catch(e){issue.value=(e as Error).message}
  finally{busy.value=false}
}
onMounted(init)
</script>

<template>
<main class="fleet">
  <div class="iam-title">
    <h2>合规规则</h2>
    <div><ElButton :icon="Refresh" :loading="loading" @click="init">刷新</ElButton>
      <ElButton v-if="can('edit')" :icon="Plus" :disabled="!data" @click="show(undefined,'new')">新建规则</ElButton>
      <ElButton v-if="can('check')" type="primary" :disabled="!data" @click="preview=true">船舶预检</ElButton>
    </div>
  </div>
  <section class="panel">
    <div class="filters">
      <ElInput v-model="query" clearable :prefix-icon="Search" placeholder="规则编号、名称或版本（如 V1）" style="width:280px"/>
      <ElSelect v-model="status" clearable placeholder="全部状态" style="width:150px">
        <ElOption v-for="s in ['PUBLISHED','DRAFT','DISABLED']" :key="s" :label="labels[s]" :value="s"/>
      </ElSelect>
      <ElSelect v-model="type" clearable placeholder="全部船型" style="width:175px">
        <ElOption v-for="s in data?.types" :key="s" :value="s"/>
      </ElSelect>
      <ElButton @click="query=status=type=''">重置</ElButton>
      <span class="note">教学模拟 · 仅用于系统验证</span>
    </div>
    <p v-if="loading">正在读取规则…</p><p v-else-if="error" class="danger">{{error}}</p>
    <div v-else-if="rows.length" class="access-grid">
      <table class="iam-list"><thead><tr><th>编号 / 版本</th><th>规则名称</th><th>适用船型</th><th>优先级</th><th>命中结论</th><th>生效区间</th><th>状态</th><th>操作</th></tr></thead>
      <tbody><tr v-for="r in rows" :key="r.id">
        <td><b>{{r.code}}</b> · V{{r.revision}}</td><td>{{r.name}}</td><td>{{r.conditions.types.join('、')||'全部'}}</td>
        <td>{{r.priority}}</td><td><ElTag :type="tone(r.decision)">{{labels[r.decision]}}</ElTag></td>
        <td>{{r.start}}<small>至 {{r.end||'长期'}}</small></td>
        <td>{{labels[r.status]}}<small v-if="r.status==='PUBLISHED'">{{r.start>data!.today?'待生效':r.end&&r.end<=data!.today?'已失效':'生效中'}}</small></td>
        <td><ElButton link type="primary" @click="show(r)">详情</ElButton>
        <ElButton v-if="can('edit')" link type="primary" @click="show(r,r.status==='DRAFT'?'edit':'copy')">{{r.status==='DRAFT'?'编辑':'新版本'}}</ElButton></td>
      </tr></tbody></table>
    </div>
    <p v-else>暂无符合条件的规则</p>
    <Pager :total="filtered.length" :page="page" :size="size" :loading="loading" @page="page=$event" @resize="size=$event"/>
  </section>
  <Preview v-if="preview&&data" :ships="data.ships" @close="preview=false"/>
  <ElDrawer v-model="open" :title="edit?'编制规则草稿':current?.code+' · V'+current?.revision+' 规则详情'" size="680px" :close-on-click-modal="false" :before-close="done=>{if(!busy)done()}">
    <fieldset v-if="current&&data" :disabled="busy" :inert="busy">
      <div class="grid">
        <label>编号<ElInput v-model="current.code" :disabled="!edit||!!current.id" placeholder="R-012"/></label>
        <label>规则名称<ElInput v-model="current.name" :disabled="!edit" maxlength="96"/></label>
        <label>优先级（数值越小越优先）<ElInputNumber v-model="current.priority" :disabled="!edit" :min="1" :max="9999" :precision="0"/></label>
        <label>命中结论<ElSelect v-model="current.decision" :disabled="!edit"><ElOption label="禁止出海" value="DENY"/><ElOption label="限制出海" value="LIMIT"/></ElSelect></label>
        <label>生效日<ElDatePicker v-model="current.start" :disabled="!edit" value-format="YYYY-MM-DD"/></label>
        <label>失效日（不含当天）<ElDatePicker v-model="current.end" :disabled="!edit" value-format="YYYY-MM-DD" placeholder="长期"/></label>
      </div>
      <label>适用船型<ElSelect v-model="current.conditions.types" multiple :disabled="!edit" placeholder="全部船型"><ElOption v-for="s in data.types" :key="s" :value="s"/></ElSelect></label>
      <div class="term">命中条件<ElSelect v-model="current.conditions.logic" :disabled="!edit" style="width:160px"><ElOption value="ANY" label="满足任一项"/><ElOption value="ALL" label="满足全部项"/></ElSelect>
        <ElButton v-if="edit" link type="primary" @click="current.conditions.terms.push({field:'crew',op:'LT',threshold:5})">添加条件</ElButton></div>
      <div class="term" v-for="(t,i) in current.conditions.terms" :key="i">
        <ElSelect v-model="t.field" :disabled="!edit" style="width:180px"><ElOption v-for="f in data.fields" :key="f.code" :value="f.code" :label="f.label"/></ElSelect>
        <ElSelect v-model="t.op" :disabled="!edit" style="width:85px"><ElOption v-for="(name,op) in ops" :key="op" :value="op" :label="name"/></ElSelect>
        <ElInputNumber v-model="t.threshold" :min="0" :max="field(t.field)?.max" :disabled="!edit" :precision="0"/>
        {{field(t.field)?.unit}}<ElButton v-if="edit&&current.conditions.terms.length>1" link type="danger" @click="current.conditions.terms.splice(i,1)">移除</ElButton>
      </div>
      <p class="basis" v-if="current.conditions.terms.some(t=>t.field==='weather')">气象等级　0 无预警 · 1 蓝色 · 2 黄色 · 3 橙色 · 4 红色</p>
      <label>整改入口<ElSelect v-model="current.conditions.entry" :disabled="!edit"><ElOption v-for="s in data.entries" :key="s" :value="s"/></ElSelect></label>
      <label>整改提示<ElInput v-model="current.guidance" :disabled="!edit" maxlength="255"/></label>
      <label v-if="edit">条款版本<ElSelect v-model="current.chunk" filterable><ElOption v-for="s in data.clauses" :key="s.id" :value="s.id" :label="s.title"/></ElSelect></label>
      <p class="basis">{{edit?clause?.title:current.clause}}　{{edit?clause?.content:current.content}}</p>
    </fieldset>
    <template #footer>
      <p v-if="issue" class="danger">{{issue}}</p>
      <p v-for="h in trials" :key="h.outcome" class="sample">{{h.outcome==='HIT'?'正例命中':'反例通过'}} · {{h.evidence.join('；')}}</p>
      <ElButton :disabled="busy" @click="open=false">关闭</ElButton>
      <ElButton :disabled="busy" @click="submit('trial')">正反例试跑</ElButton>
      <ElButton v-if="edit" type="primary" :loading="busy" @click="submit('draft')">保存草稿</ElButton>
      <ElButton v-else-if="can('publish')&&current?.status==='DRAFT'" type="primary" :loading="busy" @click="submit('publish')">校验并发布</ElButton>
      <ElButton v-else-if="can('publish')&&current?.status==='PUBLISHED'" type="danger" plain :loading="busy" @click="submit('disable')">停用版本</ElButton>
    </template>
  </ElDrawer>
</main>
</template>
<style scoped>
.note,small{color:#526b83;font-size:13px}
.note{margin-left:auto}
small{display:block;margin-top:3px}
fieldset{padding:0;margin:0;border:0;min-width:0}
.grid{display:grid;grid-template-columns:1fr 1fr;gap:0 18px}
label{display:grid;gap:6px;margin-bottom:15px}
label :deep(.el-date-editor),label :deep(.el-input-number){width:100%}
.term{display:flex;align-items:center;gap:12px;margin-bottom:12px}
.basis,.sample{background:#f0f6fc;line-height:1.6;padding:10px;text-align:left;overflow-wrap:anywhere}
.sample{font-size:13px;margin:4px 0 10px;max-height:88px;overflow:auto}
.danger{color:#af2536}
fieldset :deep(.is-disabled){--el-disabled-text-color:#374f66}
fieldset :deep(.is-disabled .el-select__selected-item){color:#374f66}
</style>

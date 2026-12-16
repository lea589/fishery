<script setup lang="ts">
import {computed,ref,watch} from 'vue'
import {ElButton,ElSelect,ElOption,ElDrawer,ElDatePicker,ElInput,ElCheckboxGroup,ElCheckbox} from 'element-plus'
import {useSession} from '../session'
import {local,beijing,type Options,type Detail,type Plan,type Member} from './types'
const props=defineProps<{options:Options;detail?:Detail}>()
const emit=defineEmits<{close:[];saved:[id:string]}>()
const auth=useSession(),original=props.detail?.trip
const form=ref<Plan>(original?{...original.plan,start:beijing(original.plan.start),end:beijing(original.plan.end),crew:[...original.plan.crew]}:
  {vesselId:props.options.boats[0]?.id,departPort:0,returnPort:0,start:local(1),end:local(25),operation:'',zone:'',crew:[],contact:''})
const members=ref<Member[]>([]),zones=ref<string[]>([]),busy=ref(false),loading=ref(false),error=ref('')
const boat=computed(()=>props.options.boats.find(b=>b.id===form.value.vesselId))
let seq=0,lastKey='',lastBody=''
watch(()=>[form.value.vesselId,form.value.start] as const,async([id,start],old)=>{
  if(!boat.value)return
  const n=++seq
  loading.value=true;error.value='';members.value=[];zones.value=[]
  const f=form.value
  f.operation=boat.value.operation
  if((!original&&!old)||old&&id!==old[0]){
    f.departPort=f.returnPort=boat.value.port
    f.crew=[];f.zone=''
  }
  try{
    const q=new URLSearchParams({vessel:String(id),at:start+'+08:00'})
    const res=await auth.api<{members:Member[];zones:string[]}>('/voyages/roster?'+q)
    if(seq!==n)return
    members.value=res.members;zones.value=res.zones
    if(!res.zones.includes(f.zone))f.zone=res.zones[0]||''
    f.crew=f.crew.filter(i=>res.members.some(m=>m.id===i))
  }catch(e){if(seq===n)error.value=(e as Error).message}
  finally{if(seq===n)loading.value=false}
},{immediate:true})
async function save(){
  if(busy.value||loading.value)return
  const f=form.value
  if(f.end<=f.start){error.value='返港时间须晚于出港时间';return}
  if(!f.zone||!f.contact.trim()){error.value='请补齐作业区、联系人和联系方式';return}
  busy.value=true;error.value=''
  try{
    const plan={...f,start:f.start+'+08:00',end:f.end+'+08:00'}
    const body=original?{version:original.version,plan}:plan
    if(lastBody!==JSON.stringify(body)){lastBody=JSON.stringify(body);lastKey=crypto.randomUUID()}
    const r=await auth.api<{id:string}>(original?'/voyages/'+original.id+'/edit':'/voyages',body,lastKey)
    emit('saved',r.id)
  }catch(e){error.value=(e as Error).message}
  finally{busy.value=false}
}
</script>
<template>
<ElDrawer :model-value="true" :title="original?'编辑报备 · '+original.number:'新建航次'" size="650px"
  :close-on-click-modal="false" :before-close="done=>{if(!busy)done()}" @closed="emit('close')">
  <p v-if="!options.boats.length">暂无授权的在册船舶。</p>
  <div v-else :inert="busy">
    <label>报备船舶<ElSelect v-model="form.vesselId" filterable :disabled="!!original">
      <ElOption v-for="s in options.boats" :key="s.id" :value="s.id" :label="s.name"/>
    </ElSelect></label>
    <div class="grid">
      <label>出发港<ElSelect v-model="form.departPort"><ElOption v-for="p in options.ports" :key="p.id" :label="p.name" :value="p.id"/></ElSelect></label>
      <label>计划回港<ElSelect v-model="form.returnPort"><ElOption v-for="p in options.ports" :key="p.id" :label="p.name" :value="p.id"/></ElSelect></label>
      <label>计划出港（北京时间）<ElDatePicker v-model="form.start" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" :clearable="false"/></label>
      <label>计划返港（北京时间）<ElDatePicker v-model="form.end" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" :clearable="false"/></label>
      <label>核定作业区<ElSelect v-model="form.zone" placeholder="暂无有效作业区"><ElOption v-for="z in zones" :key="z" :value="z"/></ElSelect></label>
      <label>作业类型<ElInput :model-value="form.operation" readonly/></label>
    </div>
    <label>联系人及联系方式<ElInput v-model="form.contact" placeholder="姓名、联系电话" maxlength="100"/></label>
    <div class="line"><b>出航名单 · 已选 {{form.crew.length}} / {{members.length}} 人</b>
      <ElButton link type="primary" :disabled="!members.length" @click="form.crew=form.crew.length===members.length?[]:members.map(m=>m.id)">{{form.crew.length===members.length&&members.length?'清空':'全选'}}</ElButton>
    </div>
    <p v-if="loading">正在核对任职…</p>
    <p v-else-if="!members.length">出港时暂无在任人员，可先保存。提交前请联系监管员补齐任职。</p>
    <ElCheckboxGroup v-model="form.crew" class="members">
      <ElCheckbox v-for="m in members" :key="m.id" :value="m.id">{{m.name}} · {{m.duty}} #{{m.id}}</ElCheckbox>
    </ElCheckboxGroup>
  </div>
  <template #footer>
    <p v-if="error" role="alert">{{error}}</p>
    <ElButton :disabled="busy" @click="emit('close')">取消</ElButton>
    <ElButton type="primary" :loading="busy" :disabled="!boat||loading" @click="save">{{original?'保存修改':'保存草稿'}}</ElButton>
  </template>
</ElDrawer>
</template>
<style scoped>
label{display:grid;gap:8px;margin-bottom:18px;min-width:0}
.grid,.members{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));column-gap:18px}
label :deep(.el-date-editor){width:100%}
.line{display:flex;align-items:center;justify-content:space-between;padding:12px 0;border-top:1px solid #dae4ed}
.members :deep(.el-checkbox){margin-right:0;height:auto;min-height:36px;white-space:normal;overflow-wrap:anywhere}
[role=alert]{color:#b32a39}
</style>

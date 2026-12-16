<script setup lang="ts">
import {ref,nextTick} from 'vue'
import {ElDrawer,ElInput,ElButton,ElSelect,ElOption,ElInputNumber,ElDatePicker,ElMessage} from 'element-plus'
import {useSession} from '../session'
import {useFleetDictionary} from '../fleetDictionary'
import {actions,type Catalog,type Dossier} from './types'
const emit=defineEmits<{saved:[id:string,transfer:boolean]}>()
const session=useSession()
const {loadOptions,types,operations,problem}=useFleetDictionary()
const blank=()=>({number:'',name:'',ownerId:'',portId:'',registryId:'',type:'',operation:'',ground:'',
  length:undefined as number|undefined,tonnage:undefined as number|undefined,power:undefined as number|undefined,
  distances:{} as Record<string,number|null>,zones:[] as string[],version:0})
const draft=ref(blank()),catalog=ref<Catalog>(),record=ref<Dossier>(),action=ref('')
const open=ref(false),busy=ref(false),error=ref(''),reason=ref(''),target=ref(''),end=ref(''),revoke=ref('')
const isForm=()=>['CREATE','EDIT'].includes(action.value)
let seq=0
async function show(kind:string,data?:Dossier,agent=''){
  const request=++seq
  action.value=kind;record.value=data;reason.value=target.value=end.value=error.value=''
  revoke.value=agent
  draft.value=data?{...data.ship,distances:Object.fromEntries(data.zones.map(z=>[z[0],Number(z[4])||null])),zones:data.zones.filter(z=>z[3]==='有效').map(z=>z[0])}:blank()
  catalog.value=undefined;open.value=true
  try{
    const [opts]=await Promise.all([session.api<Catalog>('/vessels/catalog'),loadOptions()])
    if(seq!==request)return
    if(data&&opts.owners&&!opts.owners.some(o=>o.id===data.ship.ownerId))
      opts.owners.push({id:data.ship.ownerId,name:data.ship.owner,code:'原船东，仅可保留'})
    catalog.value=opts
    if(kind==='CREATE'&&opts.managed.length===1)draft.value.portId=opts.managed[0].id
  }catch(e){if(seq===request)error.value=(e as Error).message}
}
defineExpose({show})
async function save(){
  if(busy.value)return
  error.value=''
  const ship=record.value?.ship,kind=action.value
  const d=draft.value
  if(kind!=='CREATE'&&!reason.value.trim()){error.value='请填写操作原因';return}
  if(isForm()){
    if(!d.number.trim()||!d.name.trim()||!d.ownerId||!d.portId||!d.registryId||!d.type||!d.operation||!d.ground.trim()){
      error.value='请填写船号、船名、船东、双港、船型、作业方式和渔场';return
    }
    if(!d.length||!d.tonnage||d.power==null||(!d.power&&d.type!=='非机动渔船')){
      error.value='船长、总吨位和主机功率须大于零，非机动渔船功率可为零';return
    }
  }
  busy.value=true
  let url='/vessels'+(ship?'/'+ship.id:'')
  let body:object={...d,distances:Object.fromEntries(d.zones.map(z=>[z,d.distances[z]??null])),reason:reason.value}
  if(!isForm()){
    const delegate=kind==='DELEGATE'||kind==='REVOKE'
    url+=delegate?'/delegates':'/actions'
    body={version:ship?.version,reason:reason.value,action:kind,portId:target.value,userId:target.value,end:end.value||null,revokeId:revoke.value||null}
  }
  try{
    const saved=await session.api<{id:string}>(url,body)
    open.value=false;ElMessage.success(actions[kind]+'成功')
    emit('saved',ship?.id||saved.id,kind==='TRANSFER')
  }catch(e){
    error.value=(e as Error).message
    await nextTick()
    if(error.value.includes('船号'))document.querySelector<HTMLInputElement>('.ship-number input')?.focus()
  }finally{busy.value=false}
}
</script>
<template>
<ElDrawer v-model="open" append-to-body destroy-on-close :title="actions[action]" :size="isForm()?'630px':'460px'" :close-on-click-modal="false" :show-close="!busy" :close-on-press-escape="!busy">
  <p v-if="!catalog&&!error">加载中…</p>
  <template v-if="catalog">
    <div v-if="isForm()" class="edit-grid">
      <label>船号<ElInput class="ship-number" v-model="draft.number" maxlength="48" placeholder="请输入船号"/></label>
      <label>船名<ElInput v-model="draft.name" maxlength="80" placeholder="请输入船名"/></label>
      <label>船东<ElSelect v-model="draft.ownerId" filterable placeholder="选择船东">
        <ElOption v-for="p in catalog.owners" :key="p.id" :label="p.name+' · '+p.code" :value="p.id" :disabled="p.code==='原船东，仅可保留'"/>
      </ElSelect></label>
      <label>船型<ElSelect v-model="draft.type" placeholder="选择船型">
        <ElOption v-for="o in types" :key="o.code" :label="o.name" :disabled="!o.enabled" :value="o.code"/>
      </ElSelect></label>
      <label>监管港<ElSelect v-model="draft.portId" :disabled="!!record" placeholder="选择监管港">
        <ElOption v-for="p in catalog.managed" :key="p.id" :label="p.name+' · '+p.code" :value="p.id"/>
      </ElSelect></label>
      <label>船籍港<ElSelect v-model="draft.registryId" filterable placeholder="选择船籍港">
        <ElOption v-for="p in catalog.ports" :key="p.id" :label="p.name+' · '+p.code" :value="p.id"/>
      </ElSelect></label>
      <label>船长（米）<ElInputNumber v-model="draft.length" :controls="false" :precision="2" :min="0" placeholder="请输入船长"/></label>
      <label>总吨位<ElInputNumber v-model="draft.tonnage" :controls="false" :precision="2" :min="0" placeholder="请输入总吨位"/></label>
      <label>主机功率（千瓦）<ElInputNumber v-model="draft.power" :controls="false" :precision="2" :min="0" placeholder="请输入主机功率"/></label>
      <label>作业方式<ElSelect v-model="draft.operation" placeholder="选择作业方式">
        <ElOption v-for="o in operations" :key="o.code" :label="o.name" :disabled="!o.enabled" :value="o.code"/>
      </ElSelect></label>
      <label>核定渔场<ElInput v-model="draft.ground" maxlength="80" placeholder="请输入渔场"/></label>
      <label>核定作业区版本（可选）<ElSelect v-model="draft.zones" multiple filterable placeholder="选择有效作业区">
        <ElOption v-for="p in catalog.zones" :key="p.id" :label="p.name+' · '+p.code" :value="p.id"/>
      </ElSelect></label>
      <label v-for="z in draft.zones" :key="z">{{catalog.zones.find(a=>a.id===z)?.name}} 离岸上限（米）
        <ElInputNumber :model-value="draft.distances[z]??undefined" @update:model-value="v=>draft.distances[z]=v??null" :precision="2" :min="0.01" placeholder="可选"/>
      </label>
      <small v-if="!draft.zones.length">未配置有效边界，不可自动核验。保存时会移除已失效的区域关联。</small>
      <small v-if="record?.ship.status==='ACTIVE'">在册船舶修改后须重新核验。</small>
      <small v-if="problem">字典未加载，请重新打开。</small>
    </div>
    <template v-else-if="record">
      <h3>{{record.ship.number}} · {{record.ship.name}}</h3>
      <p>{{record.ship.port}}　{{record.ship.owner}}</p>
      <p v-if="action==='CANCEL'" class="field-error">注销后仅可查阅，无法恢复。请确认船舶已离开在海状态。</p>
      <p v-if="action==='VERIFY'&&!record.zones.some(z=>z[3]==='有效')">未配置有效边界，不可自动核验作业范围。</p>
      <template v-if="action==='TRANSFER'">
        <p>转港后原航次归属保持不变。移出管辖范围后将无法继续维护该船。</p>
        <ElSelect v-model="target" filterable placeholder="选择目标监管港">
          <ElOption v-for="p in catalog.ports.filter(p=>p.id!==record?.ship.portId)" :key="p.id" :label="p.name+' · '+p.code" :value="p.id"/>
        </ElSelect>
      </template>
      <template v-if="action==='DELEGATE'">
        <ElSelect v-model="target" filterable placeholder="选择代办人">
          <ElOption v-for="p in catalog.agents.filter(p=>p.id!==record?.ship.ownerId&&p.id!==session.user?.id)" :key="p.id" :label="p.name+' · '+p.code" :value="p.id"/>
        </ElSelect>
        <label class="field">授权截止（北京时间）<ElDatePicker v-model="end" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss"/></label>
      </template>
      <p v-if="action==='REVOKE'">撤销 {{record.delegates?.find(a=>a[0]===revoke)?.[1]}} 的代办授权</p>
    </template>
    <label v-if="action!=='CREATE'" class="field">操作原因<ElInput v-model="reason" maxlength="160" placeholder="请填写操作原因" type="textarea" :rows="2"/></label>
  </template>
  <template #footer>
    <div v-if="error" role="alert" class="field-error">{{error}}</div>
    <ElButton :disabled="busy" @click="open=false">取消</ElButton>
    <ElButton :type="action==='CANCEL'?'danger':'primary'" :loading="busy" :disabled="!catalog" @click="save">{{isForm()?'保存档案':'确认'+actions[action]}}</ElButton>
  </template>
</ElDrawer>
</template>
<style scoped>
.edit-grid{display:grid;grid-template-columns:1fr 1fr;gap:16px}
.edit-grid label{display:grid;min-width:0;gap:7px}
.edit-grid .el-input-number{width:100%}
small{grid-column:1/-1;color:#986213}
</style>

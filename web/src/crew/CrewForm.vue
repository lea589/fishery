<script setup lang="ts">
import {computed,ref} from 'vue'
import {ElButton,ElDrawer,ElInput,ElSelect,ElOption,ElDatePicker,ElInputNumber,ElCheckbox,ElMessage} from 'element-plus'
import {useSession} from '../session'
import {applicable,titles,dateTime,type Options,type Mode,type Job,type RecordData} from './types'

const props=defineProps<{options:Options}>()
const emit=defineEmits<{saved:[id:string]}>()
const session=useSession()
const mode=ref<Mode>('create'),record=ref<RecordData>(),job=ref<Job>()
const open=ref(false),busy=ref(false),issue=ref(''),checked=ref(false)
const file=ref<File>(),full=ref<{number:string;phone:string}>()
const blank=()=>({name:'',docType:'居民身份证',number:'',phone:'',port:'',kind:'COMPETENCY',issuer:'',serial:'',
  start:'',end:'',duty:'',grade:'',tonnage:undefined as number|undefined,power:undefined as number|undefined,
  operations:[] as string[],vessel:'',reason:''})
const form=ref(blank())
const ship=computed(()=>props.options.vessels.find(v=>v.id===form.value.vessel))
const day=computed(()=>form.value.start?.slice(0,10)||record.value?.today||'')
function effective(kind:string){
  if(!record.value)return
  const doc=applicable(record.value,kind,day.value)
  return doc?.status==='VERIFIED'&&doc.end>=day.value?doc:undefined
}
const cert=computed(()=>effective('COMPETENCY'))
const insurance=computed(()=>effective('INSURANCE'))
function show(kind:Mode,data?:RecordData,task?:Job){
  mode.value=kind;record.value=data;job.value=task
  form.value=blank();file.value=full.value=undefined;checked.value=false;issue.value=''
  if(kind==='edit'&&data)form.value.name=data.member.name
  if(kind==='create'&&props.options.ports.length===1)form.value.port=props.options.ports[0].id
  if(kind==='bind')form.value.duty=cert.value?.scope?.duty||''
  open.value=true
}
defineExpose({show})
function select(e:Event){file.value=(e.target as HTMLInputElement).files?.[0]}
async function proof(){
  const f=file.value
  if(!f||!f.size||f.size>3145728)throw Error('请上传非空且不超过 3 MB 的凭证')
  const content=await new Promise<string>((resolve,reject)=>{
    const reader=new FileReader()
    reader.onload=()=>resolve(String(reader.result).split(',')[1])
    reader.onerror=()=>reject(Error('凭证读取失败'))
    reader.readAsDataURL(f)
  })
  return {name:f.name,content}
}
async function save(){
  if(busy.value)return
  busy.value=true;issue.value=''
  const d=form.value,m=record.value?.member
  const url='/crew/'+m?.id
  try{
    let id=m?.id
    switch(mode.value){
      case 'create':
        id=await session.api<string>('/crew',{name:d.name,docType:d.docType,number:d.number,phone:d.phone,port:d.port||null});break
      case 'edit':
        await session.api(url,{name:d.name,phone:d.phone,version:m?.version});break
      case 'cert':
        if(!checked.value)throw Error('请先核对凭证并勾选核验确认')
        await session.api(url+'/certificates',{kind:d.kind,serial:d.serial,issuer:d.issuer,start:d.start||null,end:d.end||null,
          proof:await proof(),scope:d.kind==='COMPETENCY'?{duty:d.duty,grade:d.grade,tonnage:d.tonnage,power:d.power,operations:d.operations}:null});break
      case 'bind':
        if(!d.vessel||!d.start||!d.duty)throw Error('请选择渔船、职务和上船时间')
        await session.api('/assignments',{crew:id,vessel:d.vessel,duty:d.duty,start:d.start,end:d.end||null});break
      case 'close':
        await session.api('/assignments/'+job.value?.id+'/close',{version:job.value?.version,reason:d.reason,end:d.end||null});break
      case 'reveal':
        full.value=await session.api<{number:string;phone:string}>(url+'/reveal',{reason:d.reason});return
    }
    open.value=false;ElMessage.success(titles[mode.value]+'成功')
    if(id)emit('saved',id)
  }catch(e){issue.value=(e as Error).message}
  finally{busy.value=false}
}
</script>
<template>
<ElDrawer v-model="open" :title="titles[mode]" size="550px" append-to-body destroy-on-close
 :close-on-click-modal="false" :show-close="!busy" :close-on-press-escape="!busy" @closed="if(!open){full=undefined;file=undefined;form=blank()}">
  <p v-if="record" class="person">{{record.member.name}}　{{record.member.docType}} {{record.member.number}}</p>
  <template v-if="mode==='create'||mode==='edit'">
    <label class="field">姓名<ElInput v-model="form.name" maxlength="64" placeholder="请输入姓名"/></label>
    <template v-if="mode==='create'">
      <label class="field">登记港<ElSelect v-model="form.port" placeholder="选择登记港">
        <ElOption v-for="p in options.ports" :key="p.id" :label="p.name+' · '+p.code" :value="p.id"/>
      </ElSelect></label>
      <label class="field">证件类型<ElSelect v-model="form.docType">
        <ElOption v-for="t in ['居民身份证','护照','海员证','其他']" :key="t" :label="t" :value="t"/>
      </ElSelect></label>
      <label class="field">证件号码<ElInput v-model="form.number" maxlength="64" autocomplete="off" placeholder="请输入证件号码"/></label>
    </template>
    <label class="field">手机号<ElInput v-model="form.phone" maxlength="21" autocomplete="off" :placeholder="mode==='create'?'请输入手机号':'留空保留原号码'"/></label>
    <p v-if="mode==='create'" class="muted">登记后可在详情中添加适任证书和保险凭证，再绑定任职。</p>
  </template>
  <template v-if="mode==='cert'">
    <label class="field">证照类型<ElSelect v-model="form.kind">
      <ElOption label="适任证书" value="COMPETENCY"/><ElOption label="保险凭证" value="INSURANCE"/>
    </ElSelect></label>
    <div class="pair">
      <label>证照编号<ElInput v-model="form.serial" maxlength="80" placeholder="请输入证照编号"/></label>
      <label>签发机构<ElInput v-model="form.issuer" maxlength="120" placeholder="请输入签发机构"/></label>
      <label>生效日<ElDatePicker v-model="form.start" placeholder="生效日期" value-format="YYYY-MM-DD"/></label>
      <label>到期日<ElDatePicker v-model="form.end" placeholder="到期日期" value-format="YYYY-MM-DD"/></label>
      <template v-if="form.kind==='COMPETENCY'">
        <label>适任职务<ElSelect v-model="form.duty" placeholder="选择证书职务"><ElOption v-for="s in options.duties" :key="s" :value="s"/></ElSelect></label>
        <label>适任等级<ElSelect v-model="form.grade" placeholder="选择证书等级"><ElOption v-for="s in options.grades" :key="s" :value="s"/></ElSelect></label>
        <label>总吨位上限<ElInputNumber v-model="form.tonnage" placeholder="总吨位上限" :min="0" :precision="2" :controls="false"/></label>
        <label>主机功率上限（千瓦）<ElInputNumber v-model="form.power" placeholder="功率上限" :min="0" :precision="2" :controls="false"/></label>
      </template>
    </div>
    <label class="field" v-if="form.kind==='COMPETENCY'">允许作业方式<ElSelect v-model="form.operations" multiple placeholder="选择作业方式">
      <ElOption v-for="op in options.operations" :key="op" :value="op"/></ElSelect></label>
    <label class="field">上传凭证（不超过 3 MB）<input type="file" @change="select"></label>
    <ElCheckbox v-model="checked">已核对原件，确认按新版本登记</ElCheckbox>
  </template>
  <template v-if="mode==='bind'">
    <label class="field">在册渔船<ElSelect v-model="form.vessel" filterable placeholder="选择任职渔船">
      <ElOption v-for="s in options.vessels.filter(x=>x.status==='ACTIVE')" :key="s.id" :label="s.code+' · '+s.name" :value="s.id"/>
    </ElSelect></label>
    <p v-if="ship">总吨位 {{ship.tonnage}}　主机 {{ship.power}} 千瓦　{{ship.operation}}</p>
    <label class="field">拟任职务<ElSelect v-model="form.duty" placeholder="选择拟任职务">
      <ElOption v-for="s in options.duties" :key="s" :value="s"/></ElSelect></label>
    <label class="field">上船时间（北京时间）<ElDatePicker type="datetime" v-model="form.start" placeholder="选择上船时间" value-format="YYYY-MM-DDTHH:mm:ss"/></label>
    <label class="field">计划下船时间（选填）<ElDatePicker type="datetime" v-model="form.end" placeholder="留空表示暂未确定" value-format="YYYY-MM-DDTHH:mm:ss"/></label>
    <div class="scope" v-if="cert?.scope">
      <b>{{cert.scope.duty}} · {{cert.scope.grade}}</b>　有效至 {{cert.end}}
      <p>总吨位 ≤ {{cert.scope.tonnage}}，功率 ≤ {{cert.scope.power}} 千瓦</p>
      <p>适用作业　{{cert.scope.operations.join('、')}}</p>
    </div>
    <p v-else class="muted">未找到可供匹配的适任证书</p>
    <p class="muted">{{insurance?'保险有效至 '+insurance.end:'所选上船日缺少有效保险凭证'}}</p>
    <p class="muted">项目教学规则按总吨位校验职务船员。低于 80 需四等，80 至不足 150 需三等，150 及以上需二等，均接受更高等级。</p>
  </template>
  <template v-if="mode==='close'&&job">
    <p>{{job.vessel}}　{{job.duty}}</p><p>上船时间　{{dateTime(job.start)}}</p>
    <label class="field">实际下船时间（北京时间）<ElDatePicker v-model="form.end" type="datetime" placeholder="选择下船时间" value-format="YYYY-MM-DDTHH:mm:ss"/></label>
  </template>
  <label v-if="(mode==='close'||mode==='reveal')&&!full" class="field">{{mode==='close'?'下船原因':'查看原因'}}
    <ElInput v-model="form.reason" type="textarea" :rows="3" maxlength="160" placeholder="请填写原因，不要填写证件号或手机号"/>
  </label>
  <dl v-if="full"><dt>证件号码</dt><dd>{{full.number}}</dd><dt>手机号</dt><dd>{{full.phone}}</dd></dl>
  <template #footer>
    <p v-if="issue" role="alert" class="field-error">{{issue}}</p>
    <ElButton @click="open=false" :disabled="busy">{{full?'关闭':'取消'}}</ElButton>
    <ElButton v-if="!full" type="primary" :loading="busy" @click="save">{{mode==='cert'?'核验并登记':'确认'+titles[mode]}}</ElButton>
  </template>
</ElDrawer>
</template>
<style scoped>
.pair{display:grid;grid-template-columns:1fr 1fr;gap:14px}
.pair label{display:grid;min-width:0;gap:7px}
.pair :deep(.el-input-number),.pair :deep(.el-date-editor),.field :deep(.el-date-editor){width:100%}
.scope,.person{background:#f2f7fc;padding:14px;line-height:1.9;border-radius:6px}
.muted{font-size:13px;line-height:1.8;margin-top:12px}
</style>

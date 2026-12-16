<script setup lang="ts">
import {computed,ref} from 'vue'
import {ElButton,ElInput,ElInputNumber,ElDatePicker,ElSelect,ElOption,ElDrawer,ElMessage} from 'element-plus'
import {categories,download,type Equipment,type Dossier} from './types'
import {useSession} from '../session'
const props=defineProps<{record:Dossier;editable:boolean}>()
const emit=defineEmits(['saved'])
const session=useSession()
const totals=computed(()=>categories.map(category=>{
  const rows=props.record.equipment.filter(e=>e.category===category)
  return {category,count:rows.reduce((n,e)=>n+e.quantity,0),usable:rows.reduce((n,e)=>n+e.usable,0)}
}))
const open=ref(false),saving=ref(false),issue=ref(''),file=ref<File>()
const blank=()=>({equipmentId:'',code:'',category:'救生',quantity:1,available:1,expires:null as string|null,version:0,reason:''})
const draft=ref(blank())
function edit(row?:Equipment){
  draft.value=row?{...row,equipmentId:row.id,reason:''}:blank()
  issue.value='';file.value=undefined;open.value=true
}
function select(e:Event){file.value=(e.target as HTMLInputElement).files?.[0]}
const path=()=>'/vessels/'+props.record.ship.id+'/equipment'
async function save(){
  saving.value=true;issue.value=''
  try{
    const d=draft.value
    if(!d.code.trim()||d.quantity==null||d.available==null||d.available>d.quantity)throw Error('请填写设备编号、总数和不超过总数的可用数')
    if(file.value&&file.value.size>3145728)throw Error('凭证不能超过 3 MB')
    const proof=file.value?{name:file.value.name,content:await new Promise<string>((resolve,reject)=>{
      const reader=new FileReader()
      reader.onload=()=>resolve(String(reader.result).split(',')[1])
      reader.onerror=()=>reject(Error('文件读取失败'))
      reader.readAsDataURL(file.value!)
    })}:null
    await session.api(path(),{...d,equipmentId:d.equipmentId||null,shipVersion:props.record.ship.version,proof})
    ElMessage.success('设备已保存');open.value=false;emit('saved')
  }catch(e){issue.value=(e as Error).message}
  finally{saving.value=false}
}
async function getFile(row:Equipment){
  try{
    const data=await session.api<{name:string;content:string}>(path()+'/'+row.id+'/document')
    download(data.name,new Blob([Uint8Array.from(atob(data.content),c=>c.charCodeAt(0))]))
  }catch(e){ElMessage.error((e as Error).message)}
}
</script>
<template>
  <div class="iam-title"><b>有效可用 / 总数</b><ElButton v-if="editable" type="primary" @click="edit()">登记设备</ElButton></div>
  <div class="summary"><span v-for="t in totals" :key="t.category">{{t.category}}　<b>{{t.usable}} / {{t.count}}</b></span></div>
  <p class="muted">过期设备的有效可用量按 0 计算，检验到期日当天仍计入。</p>
  <div class="access-grid"><table class="iam-list"><thead><tr><th>编号</th><th>类别</th><th>可用 / 总数</th><th>检验到期</th><th>核验人</th><th>操作</th></tr></thead>
    <tbody><tr v-for="row in record.equipment" :key="row.id"><td>{{row.code}}</td><td>{{row.category}}</td><td>{{row.usable}} / {{row.quantity}}</td>
      <td>{{row.expires||'不适用'}}</td><td>{{row.verifier}}</td><td>
        <ElButton link v-if="row.fileName" type="primary" @click="getFile(row)">下载凭证</ElButton>
        <ElButton link v-if="editable" type="primary" @click="edit(row)">编辑</ElButton>
      </td></tr></tbody>
  </table></div>
  <p v-if="!record.equipment.length" class="muted">暂无设备登记记录</p>
  <ElDrawer v-model="open" :title="draft.equipmentId?'编辑设备':'登记设备'" append-to-body destroy-on-close size="430px" :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving">
    <label class="field">设备编号<ElInput maxlength="48" v-model="draft.code" placeholder="请输入船内唯一编号"/></label>
    <label class="field">类别<ElSelect v-model="draft.category"><ElOption v-for="c in categories" :key="c" :label="c" :value="c"/></ElSelect></label>
    <label class="field">总数<ElInputNumber v-model="draft.quantity" :min="0" :precision="0"/></label>
    <label class="field">登记可用数<ElInputNumber v-model="draft.available" :min="0" :precision="0"/></label>
    <label class="field">检验到期日（可选）<ElDatePicker v-model="draft.expires" value-format="YYYY-MM-DD"/></label>
    <label class="field">凭证（可选，3 MB 以内，留空保留原件）<input type="file" @change="select"></label>
    <label v-if="draft.equipmentId" class="field">变更原因<ElInput v-model="draft.reason" maxlength="160"/></label>
    <p>本次核验人　{{session.user?.name}}</p>
    <p v-if="issue" class="field-error" role="alert">{{issue}}</p>
    <template #footer><ElButton @click="open=false" :disabled="saving">取消</ElButton><ElButton type="primary" :loading="saving" @click="save">保存设备</ElButton></template>
  </ElDrawer>
</template>
<style scoped>.summary{display:flex;justify-content:space-between;padding:16px;background:#f1f6fb}</style>

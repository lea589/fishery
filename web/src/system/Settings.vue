<script setup lang="ts">
import {computed,onMounted,ref} from 'vue'
import {ElButton,ElInput,ElInputNumber,ElSelect,ElOption,ElDatePicker,ElDrawer,ElMessage,ElSwitch,ElTag} from 'element-plus'
import {Refresh} from '@element-plus/icons-vue'
import {useSession} from '../session'
import {useRoute} from 'vue-router'
import {time} from './access'

interface Spec {key:string;name:string;unit:string;initial:number;min:number;max:number;perPort:boolean;usage:string}
interface Revision {revision:number;value:number;unit:string;effective:string;editor:string;reason:string;inherit:boolean}
interface Row {spec:Spec;value:number;source:string;revision:number;current:Revision|null;pending:Revision|null}
interface Port {name:string;code:string}
const auth=useSession()
const canWrite=computed(()=>auth.user?.permissions.includes('settings:write'))
const scope=ref('GLOBAL'),ports=ref<Port[]>([]),items=ref<Row[]>([]),history=ref<Revision[]>([])
const loading=ref(false),error=ref(''),issue=ref(''),open=ref(false),saving=ref(false),editing=ref(false)
const selected=ref<Row>(),value=ref<number>(),inherit=ref(false),effective=ref(''),reason=ref('')
const range=computed(()=>scope.value==='GLOBAL'?'全局':ports.value.find(p=>'PORT:'+p.code===scope.value)?.name)
const path='/access/settings'
async function load(){
  loading.value=true
  error.value=''
  try{
    const data=await auth.api<{items:Row[];ports:Port[]}>(path+'?scope='+encodeURIComponent(scope.value))
    items.value=data.items
    ports.value=data.ports
  }catch(e){error.value=(e as Error).message;items.value=[]}
  finally{loading.value=false}
}
let sequence=0
async function versions(row:Row){
  const current=++sequence
  selected.value=row;editing.value=false;open.value=true;issue.value='';history.value=[]
  try{
    const data=await auth.api<Revision[]>(path+'/history?'+new URLSearchParams({key:row.spec.key,scope:scope.value}))
    if(current===sequence)history.value=data
  }catch(e){if(current===sequence)issue.value=(e as Error).message}
}
function edit(row:Row,version?:Revision){
  sequence++
  issue.value=''
  selected.value=row
  value.value=version?.value??row.value
  inherit.value=version?.inherit??false
  effective.value=''
  reason.value=version?'恢复版本 V'+version.revision:''
  editing.value=open.value=true
}
async function publish(){
  if(!selected.value||saving.value)return
  const {spec,revision}=selected.value
  if(!reason.value.trim()){issue.value='请填写变更原因';return}
  if(!inherit.value&&!Number.isInteger(value.value)){issue.value='请输入整数';return}
  saving.value=true
  try{
    await auth.api(path,{key:spec.key,scope:scope.value,revision,value:value.value,inherit:inherit.value,effective:effective.value||null,reason:reason.value.trim()})
    open.value=false
    ElMessage.success('已发布新版本')
    await load()
  }catch(e){issue.value=(e as Error).message}
  finally{saving.value=false}
}
const route=useRoute()
onMounted(async()=>{
  const {scope:target,key}=route.query
  if(typeof target==='string'&&target.startsWith('PORT:'))scope.value=target
  await load()
  if(error.value&&scope.value!=='GLOBAL'){
    ElMessage.warning('关联港口当前不可用，已返回全局参数')
    scope.value='GLOBAL'
    await load()
    return
  }
  const row=items.value.find(item=>item.spec.key===key)
  if(row)await versions(row)
})
</script>
<template>
  <main class="fleet">
    <div class="iam-title"><h2>系统参数</h2><ElButton :icon="Refresh" :loading="loading" @click="load">刷新</ElButton></div>
    <section class="panel">
      <div class="filters">适用范围
        <ElSelect v-model="scope" aria-label="适用范围" :disabled="loading" style="width:205px" @change="load">
          <ElOption label="全局" value="GLOBAL"/>
          <ElOption v-for="p in ports" :key="p.code" :label="p.name" :value="'PORT:'+p.code"/>
        </ElSelect>
        <span class="tip">{{scope==='GLOBAL'?'港口可覆盖支持分港配置的参数。':'未单独设置的参数自动继承全局值。'}}时间均为北京时间。</span>
      </div>
      <p v-if="error" role="alert">{{error}}</p>
      <div v-else class="access-grid">
        <table><thead><tr><th>参数名称 / 键</th><th>应用模块</th><th>当前值</th><th>来源</th><th>生效版本</th><th>操作</th></tr></thead>
          <tbody><tr v-for="r in items" :key="r.spec.key">
            <td><b>{{r.spec.name}}</b><small>{{r.spec.key}}</small></td>
            <td>{{r.spec.usage}}<small v-if="r.spec.perPort">支持分港配置</small></td>
            <td><strong>{{r.value}}</strong> {{r.spec.unit}}</td><td>{{r.source}}</td>
            <td>{{r.current?'V'+r.current.revision:'—'}}<small v-if="r.current">{{time(r.current.effective)}}</small>
              <ElTag v-if="r.pending" type="warning" size="small">V{{r.pending.revision}} 待生效</ElTag></td>
            <td><ElButton v-if="canWrite" link type="primary" :disabled="loading" @click="edit(r)">调整</ElButton>
              <ElButton link type="primary" :disabled="loading" @click="versions(r)">版本记录</ElButton></td>
          </tr></tbody>
        </table>
      </div>
    </section>
    <ElDrawer v-model="open" :title="editing?'调整参数':'版本记录'" size="490px" destroy-on-close
      :show-close="!saving" :close-on-press-escape="!saving" :close-on-click-modal="false">
      <template v-if="selected">
        <h3>{{selected.spec.name}}</h3>
        <p class="muted">{{range}} · 当前 {{selected.value}} {{selected.spec.unit}} · 默认 {{selected.spec.initial}} {{selected.spec.unit}}</p>
        <div v-if="editing" :inert="saving">
          <ElSwitch v-if="scope!=='GLOBAL'" v-model="inherit" active-text="继承全局" inactive-text="单独设置"/>
          <label class="field" v-if="!inherit">参数值（{{selected.spec.unit}}）
            <ElInputNumber v-model="value" :precision="0" :min="selected.spec.min" :max="selected.spec.max"/>
          </label>
          <span class="tip">有效范围 {{selected.spec.min}} 至 {{selected.spec.max}}</span>
          <label class="field">生效时间（北京时间）
            <ElDatePicker v-model="effective" type="datetime" format="YYYY-MM-DD HH:mm:ss" value-format="YYYY-MM-DDTHH:mm:ss" placeholder="留空立即生效" style="width:100%"/>
          </label>
          <label class="field">变更原因<ElInput v-model="reason" type="textarea" :rows="3" maxlength="160" show-word-limit placeholder="请填写变更原因"/></label>
          <p class="tip">发布后保留历史版本。已到生效时间的版本中，以版本号最高的为准。</p>
          <p v-if="selected.pending" class="field-error">V{{selected.pending.revision}} 计划于 {{time(selected.pending.effective)}} 生效。立即发布会覆盖该计划。</p>
        </div>
        <template v-else>
          <p v-if="!history.length&&!issue" class="muted">当前范围暂无发布记录。</p>
          <article v-for="v in history" :key="v.revision">
            <b>V{{v.revision}}　{{v.inherit?'继承全局':v.value+' '+v.unit}}</b>
            <ElButton v-if="canWrite" link type="primary" @click="edit(selected,v)">以此版本重新发布</ElButton>
            <small>{{time(v.effective)}} 生效 · {{v.editor}}</small>
            <p>{{v.reason}}</p>
          </article>
        </template>
        <p role="alert" v-if="issue" class="field-error">{{issue}}</p>
      </template>
      <template #footer><ElButton :disabled="saving" @click="open=false">{{editing?'取消':'关闭'}}</ElButton>
        <ElButton v-if="editing" type="primary" :loading="saving" @click="publish">发布新版本</ElButton>
      </template>
    </ElDrawer>
  </main>
</template>
<style scoped>
.tip,small{font-size:13px;color:var(--fish-muted);line-height:1.7}
small{display:block;margin-top:4px}
article{border-top:1px solid var(--fish-line);padding:16px 0;overflow-wrap:anywhere}
article .el-button{float:right}
article p{margin-top:8px}
</style>

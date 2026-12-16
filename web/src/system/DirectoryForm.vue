<script setup lang="ts">
import {computed,ref} from 'vue'
import {ElDrawer,ElButton,ElForm,ElFormItem,ElInput,ElSelect,ElOption,ElMessage,type FormInstance} from 'element-plus'
import {useSession} from '../session'
import {paths,type Org,type Port} from './directory'
import type {OrgOption} from './access'

const props=defineProps<{kind:'orgs'|'ports';orgs:OrgOption[]}>()
const emit=defineEmits<{saved:[]}>()
const auth=useSession(),open=ref(false),busy=ref(false),error=ref('')
const current=ref<Org|Port>(),form=ref<FormInstance>()
const draft=ref({name:'',code:'',parent:''})
const port=computed(()=>props.kind==='ports')
const label=computed(()=>port.value?'港口':'机构')
const options=computed(()=>paths(props.orgs).filter(o=>port.value||!current.value||!o.ids.has(current.value.id)))
function show(item?:Org|Port,parent=''){
  error.value=''
  current.value=item
  draft.value={name:item?.name||'',code:item&&'code' in item?item.code:'',
    parent:item?('code' in item?item.orgId:item.parentId||''):parent}
  open.value=true
}
defineExpose({show})
async function save(){
  if(busy.value)return
  busy.value=true
  error.value=''
  try{
    if(!await form.value?.validate().catch(()=>false))return
    const item=current.value
    const fields=port.value?{orgId:draft.value.parent,code:draft.value.code.toUpperCase()}:{parentId:draft.value.parent||null}
    await auth.api('/access/'+props.kind+(item?'/'+item.id:''),{...fields,name:draft.value.name.trim(),version:item?.version})
    open.value=false
    ElMessage.success(label.value+(item?'已更新':'已新增'))
    emit('saved')
  }catch(e){error.value=(e as Error).message}
  finally{busy.value=false}
}
</script>
<template>
  <ElDrawer v-model="open" size="460px" :title="(current?'编辑':'新增')+label" destroy-on-close
    :close-on-click-modal="false" :show-close="!busy" :close-on-press-escape="!busy">
    <ElForm ref="form" :model="draft" :disabled="busy" label-position="top" @submit.prevent="save">
      <ElFormItem :label="label+'名称'" prop="name" :rules="[{required:true,whitespace:true,message:'请填写'+label+'名称'}]">
        <ElInput v-model.trim="draft.name" :placeholder="'请输入'+label+'名称'" maxlength="80" show-word-limit/>
      </ElFormItem>
      <ElFormItem v-if="port" label="港口编码" prop="code" :rules="[{required:true,pattern:/^[A-Za-z0-9][A-Za-z0-9_-]{0,31}$/,message:'以字母或数字开头，可使用下划线和短横线'}]">
        <ElInput v-model.trim="draft.code" placeholder="如 ZJ，保存后不可修改" :disabled="!!current" maxlength="32"/>
      </ElFormItem>
      <ElFormItem :label="port?'主管机构':'上级机构'" prop="parent" :rules="[{required:port,message:'请选择主管机构'}]">
        <ElSelect v-model="draft.parent" filterable :clearable="!port" value-on-clear="" :placeholder="port?'请选择主管机构':'顶级机构'">
          <ElOption v-if="!port" label="顶级机构" value=""/>
          <ElOption v-for="o in options" :key="o.id" :label="o.label" :value="o.id"/>
        </ElSelect>
      </ElFormItem>
      <p v-if="port" class="muted">主管机构负责管理该港口。变更归属会保留原有的账号授权、监管船舶和船籍登记。</p>
      <p v-else class="muted">同一上级下的机构名称不能重复。变更层级不会自动授予下级港口的查阅权限。</p>
    </ElForm>
    <template #footer>
      <p v-if="error" class="field-error" role="alert">{{error}}</p>
      <ElButton :disabled="busy" @click="open=false">取消</ElButton>
      <ElButton :loading="busy" type="primary" @click="save">{{current?'保存修改':'创建'+label}}</ElButton>
    </template>
  </ElDrawer>
</template>

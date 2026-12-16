<script setup lang="ts">
import {ref,computed} from 'vue'
import {ElDrawer,ElForm,ElFormItem,ElButton,ElSwitch,ElInput,ElInputNumber,ElMessage,type FormInstance} from 'element-plus'
import {useSession} from '../session'
import {dictionaryPath,itemPath,codeLimit,type DictionaryRow,type DictionaryType} from './dictionary'

const auth=useSession()
const emit=defineEmits<{saved:[type:string]}>()
const open=ref(false),saving=ref(false),error=ref('')
const original=ref<DictionaryRow>(),parent=ref<DictionaryType>()
const form=ref<FormInstance>()
const draft=ref({name:'',code:'',sort:10,enabled:true})
const label=computed(()=>parent.value?'字典项':'字典类型')
function show(group?:DictionaryType,row?:DictionaryRow,next=10){
  parent.value=group
  original.value=row
  draft.value={name:row?.name||'',code:row?.code||'',sort:row?.sort??Math.min(next,9999),enabled:row?.enabled??true}
  error.value=''
  open.value=true
}
defineExpose({show})
async function save(){
  if(saving.value)return
  saving.value=true
  error.value=''
  try{
    if(!await form.value?.validate().catch(()=>false))return
    const path=parent.value?itemPath(parent.value.code):dictionaryPath
    const code=original.value?.code||draft.value.code.trim().toUpperCase()
    await auth.api(path+(original.value?'/update':''),{...draft.value,code,version:original.value?.version})
    open.value=false
    ElMessage.closeAll('success')
    ElMessage.success(label.value+'已保存')
    emit('saved',parent.value?.code||code)
  }catch(e){error.value=(e as Error).message}
  finally{saving.value=false}
}
</script>
<template>
  <ElDrawer v-model="open" size="440px" destroy-on-close :title="(original?'编辑':'新增')+label"
    :show-close="!saving" :close-on-click-modal="false" :close-on-press-escape="!saving">
    <p v-if="parent" class="muted">所属类型　{{parent.name}}</p>
    <ElForm ref="form" label-position="top" :model="draft" :disabled="saving" @submit.prevent="save">
      <ElFormItem label="显示名称" prop="name" :rules="[{required:true,whitespace:true,message:'请填写显示名称'}]">
        <ElInput v-model.trim="draft.name" :maxlength="parent?80:64" show-word-limit placeholder="请输入显示名称"/>
      </ElFormItem>
      <ElFormItem label="编码" prop="code" :rules="original?[]:[{required:true,pattern:/^[a-zA-Z0-9][a-zA-Z0-9_-]*$/,message:'请以字母或数字开头，可用下划线和短横线'}]">
        <ElInput v-model.trim="draft.code" :disabled="!!original" :maxlength="codeLimit(parent?.code)" placeholder="保存后不可修改，字母自动转大写"/>
      </ElFormItem>
      <ElFormItem label="排序" prop="sort" :rules="[{required:true,type:'integer',message:'请输入 0 到 9999 之间的整数'}]">
        <ElInputNumber v-model="draft.sort" :min="0" :max="9999" :precision="0" controls-position="right"/>
        <span class="hint">数值越小越靠前</span>
      </ElFormItem>
      <ElFormItem label="状态"><ElSwitch v-model="draft.enabled" active-text="启用" inactive-text="停用"/></ElFormItem>
    </ElForm>
    <p v-if="error" role="alert" class="field-error">{{error}}</p>
    <template #footer>
      <ElButton :disabled="saving" @click="open=false">取消</ElButton>
      <ElButton type="primary" :loading="saving" @click="save">{{original?'保存修改':'创建'+label}}</ElButton>
    </template>
  </ElDrawer>
</template>
<style scoped>.hint{margin-left:12px;color:var(--fish-muted);font-size:13px}</style>

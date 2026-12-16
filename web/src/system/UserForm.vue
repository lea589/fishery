<script setup lang="ts">
import {ref,computed,nextTick} from 'vue'
import {ElButton,ElCheckbox,ElCheckboxGroup,ElDrawer,ElMessage,ElMessageBox,ElSwitch,ElInput,ElSelect,ElOption,ElForm,ElFormItem,type FormInstance} from 'element-plus'
import {useSession} from '../session'
import {paths} from './directory'
import PasswordFields from '../PasswordFields.vue'
import type {Account,Catalog} from './access'

const props=defineProps<{catalog:Catalog}>()
const orgs=computed(()=>paths(props.catalog.orgs))
const portGroups=computed(()=>orgs.value.map(org=>({...org,ports:props.catalog.ports.filter(p=>p.orgId===org.id)})).filter(o=>o.ports.length))
const emit=defineEmits<{saved:[created:boolean]}>()
const auth=useSession()
const open=ref(false),saving=ref(false),reset=ref(false),issue=ref('')
const target=ref<Account>(),form=ref<FormInstance>(),fields=ref<InstanceType<typeof PasswordFields>>()
const draft=ref({login:'',name:'',orgId:'',enabled:true,roles:[] as string[],ports:[] as string[]})
const title=computed(()=>!target.value?'新增用户':(reset.value?'重置密码':'编辑用户')+' · '+target.value.login)

function edit(item?:Account,passwordOnly=false){
  if(saving.value)return
  target.value=item
  reset.value=passwordOnly
  issue.value=''
  draft.value={login:item?.login||'',name:item?.name||'',orgId:item?.orgId||'',enabled:item?.enabled??true,
    roles:[...item?.roles||[]],ports:[...item?.ports||[]]}
  open.value=true
}
defineExpose({edit})
async function save(){
  if(saving.value)return
  issue.value=''
  const user=target.value
  saving.value=true
  try{
    if(!reset.value && !await form.value?.validate().catch(()=>false))return
    const password=fields.value?.value()
    if((!user||reset.value)&&!password){
      await nextTick()
      document.querySelector('.user-editor .field-error')?.scrollIntoView({block:'center'})
      return
    }
    const {login,...values}=draft.value
    const profile={...values,version:user?.version??0}
    if(!user)await auth.api('/access/users',{login,profile,password})
    else if(reset.value){
      const confirmed=await ElMessageBox.confirm(
        '重置后，'+user.name+'（'+user.login+'）的原密码和所有登录会话将失效。账号启停状态保持不变。',
        '确认重置密码',{confirmButtonText:'确认重置',cancelButtonText:'返回',type:'warning'}
      ).then(()=>true,()=>false)
      if(!confirmed)return
      await auth.api('/access/users/'+user.id+'/password',{version:user.version,password})
    }else await auth.api('/access/users/'+user.id,profile)
    open.value=false
    ElMessage.success(!user?'已新增用户':reset.value?'已重置密码':'已保存用户信息')
    emit('saved',!user)
  }catch(e){issue.value=(e as Error).message}
  finally{saving.value=false}
}
</script>
<template>
  <ElDrawer v-model="open" class="user-editor" size="min(100%,460px)" destroy-on-close :title="title"
    :show-close="!saving" :close-on-click-modal="false" :close-on-press-escape="!saving">
    <div :inert="saving">
      <template v-if="reset">
        <p>为 {{draft.name}}（{{draft.login}}）设置新密码。</p>
        <PasswordFields ref="fields"/>
      </template>
      <ElForm v-else ref="form" :model="draft" label-position="top" scroll-to-error @submit.prevent="save">
        <ElFormItem label="登录账号" prop="login" :rules="target?[]:[{required:true,pattern:/^[a-zA-Z0-9._-]{3,64}$/,message:'请输入 3 至 64 位字母、数字、点、下划线或短横线'}]">
          <ElInput v-model.trim="draft.login" maxlength="64" :disabled="!!target" placeholder="保存后不可修改" autocomplete="off"/>
        </ElFormItem>
        <ElFormItem label="姓名" prop="name" :rules="[{required:true,whitespace:true,message:'请输入姓名'}]">
          <ElInput v-model.trim="draft.name" maxlength="64" placeholder="请输入姓名"/>
        </ElFormItem>
        <ElFormItem label="所属机构" prop="orgId" :rules="[{required:true,message:'请选择所属机构'}]">
          <ElSelect v-model="draft.orgId" placeholder="请选择所属机构">
            <ElOption v-for="o in orgs" :key="o.id" :value="o.id" :label="o.label"/>
          </ElSelect>
        </ElFormItem>
        <ElFormItem label="账号状态">
          <ElSwitch v-model="draft.enabled" :disabled="target&&!target.initialized" active-text="启用" inactive-text="停用"/>
          <small v-if="target&&!target.initialized" class="field-error">密码未初始化，请先重置密码再启用。</small>
        </ElFormItem>
        <ElFormItem label="分配角色" prop="roles" :rules="[{type:'array',required:draft.enabled,message:'启用账号至少需要一个角色'}]">
          <ElCheckboxGroup v-model="draft.roles">
            <ElCheckbox v-for="r in catalog.roles.filter(r=>r.code!=='ADMIN')" :key="r.id" :value="r.id">{{r.name}}</ElCheckbox>
          </ElCheckboxGroup>
        </ElFormItem>
        <ElFormItem label="管辖港">
          <ElCheckboxGroup v-model="draft.ports">
            <div v-for="group in portGroups" :key="group.id">
              <small>{{group.label}}</small>
              <div><ElCheckbox v-for="p in group.ports" :key="p.id" :value="p.id">{{p.name}} · {{p.code}}</ElCheckbox></div>
            </div>
          </ElCheckboxGroup>
          <small class="muted">选择港口会扩展用户可见的船舶范围。</small>
        </ElFormItem>
        <PasswordFields v-if="!target" ref="fields" initial/>
      </ElForm>
    </div>
    <template #footer>
      <p v-if="issue" class="field-error" role="alert">{{issue}}</p>
      <ElButton :disabled="saving" @click="open=false">取消</ElButton>
      <ElButton type="primary" :loading="saving" @click="save">{{reset?'重置密码':target?'保存修改':'创建用户'}}</ElButton>
    </template>
  </ElDrawer>
</template>

<script setup lang="ts">
import {ref} from 'vue'
import {ElDrawer,ElButton,ElInput,ElMessage,ElTabs,ElTabPane,ElForm,ElFormItem,type FormInstance} from 'element-plus'
import {User} from '@element-plus/icons-vue'
import {useSession} from './session'
import PasswordFields from './PasswordFields.vue'
const session=useSession()
const open=ref(false),busy=ref(false),current=ref(''),error=ref('')
const fields=ref<InstanceType<typeof PasswordFields>>()
interface Contact {phone:string;email:string;version:number}
const contact=ref<Contact>({phone:'',email:'',version:0})
const tab=ref('contact'),loading=ref(false),problem=ref(''),contactForm=ref<FormInstance>()
let sequence=0
async function load(){
  contact.value={phone:'',email:'',version:-1}
  const request=++sequence
  loading.value=true
  problem.value=''
  try{
    const [value]=await Promise.all([session.api<Contact>('/access/profile'),session.restore()])
    if(request===sequence)contact.value=value
  }catch(e){if(request===sequence)problem.value=(e as Error).message}
  finally{if(request===sequence)loading.value=false}
}
async function show(){
  tab.value='contact'
  open.value=true
  await load()
}
async function save(){
  if(busy.value||loading.value)return
  busy.value=true
  problem.value=''
  try{
    if(!await contactForm.value?.validate().catch(()=>false))return
    contact.value=await session.api<Contact>('/access/profile',contact.value)
    ElMessage.success('联系方式已更新')
  }catch(e){problem.value=(e as Error).message}
  finally{busy.value=false}
}
async function change(){
  if(busy.value)return
  error.value=''
  if(!current.value){error.value='请输入原密码';return}
  const password=fields.value?.value()
  if(!password)return
  if(password===current.value){error.value='新密码不能与原密码相同';return}
  busy.value=true
  try{
    await session.api('/access/password',{currentPassword:current.value,password})
    session.user=undefined
    ElMessage.success('密码已修改，请重新登录')
  }catch(e){error.value=(e as Error).message}
  finally{busy.value=false}
}
defineExpose({show})
</script>
<template>
  <ElButton class="account" text :icon="User" @click="show">
    <span class="who">{{session.user?.name}} · </span>个人中心
  </ElButton>
  <ElDrawer v-model="open" append-to-body destroy-on-close size="min(100%,440px)" title="个人中心"
    :close-on-click-modal="false" :show-close="!busy" :close-on-press-escape="!busy" @closed="current='';error=''">
    <dl v-if="session.user" class="identity">
      <dt>账号</dt><dd>{{session.user.login}}</dd>
      <dt>姓名</dt><dd>{{session.user.name}}</dd>
      <dt>所属机构</dt><dd>{{session.user.org}}</dd>
      <dt>角色</dt><dd>{{session.user.roles.join('、')||'未分配'}}</dd>
      <dt>管辖港</dt><dd>{{session.user.ports?.join('、')||'未分配'}}</dd>
    </dl>
    <ElTabs v-model="tab">
      <ElTabPane label="个人资料" name="contact" :disabled="busy">
        <p class="muted">可自行修改联系方式。姓名、机构和授权由管理员维护。</p>
        <p v-if="problem" role="alert" class="field-error">{{problem}} <ElButton link @click="load">重新加载</ElButton></p>
        <p v-if="loading">正在加载…</p>
        <ElForm v-else-if="contact.version>=0" ref="contactForm" :model="contact" label-position="top" :disabled="busy" @submit.prevent="save">
          <ElFormItem prop="phone" label="联系电话" :rules="[{pattern:/^[+]?[0-9]{7,20}$/,message:'请输入 7 至 20 位数字，可带国际区号'}]">
            <ElInput v-model.trim="contact.phone" placeholder="选填" autocomplete="tel" maxlength="21"/>
          </ElFormItem>
          <ElFormItem prop="email" label="邮箱" :rules="[{type:'email',message:'请输入有效的邮箱地址'}]">
            <ElInput v-model.trim="contact.email" placeholder="选填" autocomplete="email" maxlength="254"/>
          </ElFormItem>
          <ElButton native-type="submit" type="primary" :loading="busy">保存资料</ElButton>
        </ElForm>
      </ElTabPane>
      <ElTabPane label="修改密码" name="password" :disabled="busy">
    <p class="muted">修改后，所有已登录设备都需要重新登录。</p>
    <form :inert="busy" @submit.prevent="change">
      <label class="field">原密码<ElInput v-model="current" type="password" autocomplete="current-password" show-password placeholder="请输入当前密码"/></label>
      <p v-if="error.includes('原密码')" role="alert" class="field-error">{{error}}</p>
      <PasswordFields ref="fields"/>
      <p v-if="error&&!error.includes('原密码')" class="field-error" role="alert">{{error}}</p>
      <ElButton type="primary" native-type="submit" :loading="busy" style="margin-top:22px">修改密码并重新登录</ElButton>
    </form>
      </ElTabPane>
    </ElTabs>
  </ElDrawer>
</template>
<style scoped>
.identity{display:grid;grid-template-columns:80px 1fr;gap:12px;padding:18px;background:#f3f7fb;border-radius:8px;margin:0 0 24px}
.identity dd{margin:0;overflow-wrap:anywhere}
.who{max-width:160px;overflow:hidden;text-overflow:ellipsis;white-space:pre}
@media(max-width:620px){.who{display:none}}
</style>
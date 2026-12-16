<script setup lang="ts">
import {computed,ref} from 'vue'
import {ElButton,ElDrawer,ElForm,ElFormItem,ElInput,ElMessage,ElTree,type FormInstance} from 'element-plus'
import {useSession} from '../session'
import type {Permission,Role} from './access'

const props=defineProps<{permissions:Permission[]}>()
const emit=defineEmits<{saved:[created:boolean]}>()
const auth=useSession()
const open=ref(false),saving=ref(false),issue=ref('')
const role=ref<Role>(),form=ref<FormInstance>(),tree=ref<InstanceType<typeof ElTree>>()
const draft=ref({code:'',name:''}),selected=ref<string[]>([])
const locked=computed(()=>role.value?.code==='ADMIN')
const title=computed(()=>locked.value?'查看角色':role.value?'编辑角色':'新增角色')
interface Node {id:string;label:string;disabled:boolean;kind?:string;children?:Node[]}
const groups=computed(()=>{
  const sections=new Map<string,Node>()
  for(const item of props.permissions){
    const key=item.code.split(':')[0]
    if(!sections.has(key))sections.set(key,{
      id:'section-'+key,label:({voyage:'出海报备',rule:'合规规则',license:'证照管理',crew:'船员管理',analytics:'监管统计',fleet:'基础档案',iam:'系统管理',directory:'机构与港口',dict:'数据字典',settings:'系统参数'} as Record<string,string>)[key]||key,
      disabled:locked.value,children:[]
    })
    const reserved=item.code==='iam:manage'
    sections.get(key)!.children!.push({id:item.id,label:item.name,disabled:locked.value||reserved,
      kind:reserved?'管理员专属':item.parentId?'操作':'菜单'})
  }
  return [...sections.values()]
})
function edit(item?:Role){
  role.value=item
  issue.value=''
  draft.value={code:item?.code||'',name:item?.name||''}
  selected.value=[...item?.permissions||[]]
  open.value=true
}
defineExpose({edit})
function check(node:Node){
  const keys=new Set((tree.value?.getCheckedKeys(true)||[]).map(String))
  // Selecting a detail operation also grants its menu. Removing a menu clears its operations.
  const changed=props.permissions.find(p=>p.id===node.id)
  let parent=changed&&keys.has(changed.id)?changed.parentId:null
  while(parent&&!keys.has(parent)){
    keys.add(parent)
    parent=props.permissions.find(p=>p.id===parent)?.parentId??null
  }
  for(const p of props.permissions){
    if(p.parentId&&!keys.has(p.parentId))keys.delete(p.id)
    if(p.code==='iam:manage'&&!locked.value)keys.delete(p.id)
  }
  selected.value=[...keys]
  tree.value?.setCheckedKeys(selected.value)
}
async function save(){
  if(saving.value||locked.value)return
  issue.value=''
  saving.value=true
  try{
    if(!await form.value?.validate().catch(()=>false))return
    const input={name:draft.value.name.trim(),permissions:selected.value}
    if(role.value)await auth.api('/access/roles/'+role.value.id,{...input,version:role.value.version})
    else await auth.api('/access/roles',{...input,code:draft.value.code.trim().toUpperCase()})
    open.value=false
    ElMessage.success(role.value?'角色已更新':'角色已创建')
    emit('saved',!role.value)
  }catch(e){issue.value=(e as Error).message}
  finally{saving.value=false}
}
</script>
<template>
  <ElDrawer v-model="open" :title="title" size="500px" destroy-on-close
    :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <ElForm ref="form" :model="draft" label-position="top" :disabled="locked||saving" @submit.prevent="save">
      <ElFormItem label="角色名称" prop="name" :rules="[{required:true,whitespace:true,message:'请填写角色名称'}]">
        <ElInput v-model.trim="draft.name" maxlength="48" placeholder="例如：档案观察员"/>
      </ElFormItem>
      <ElFormItem label="角色编码" prop="code" :rules="[{required:true,pattern:/^[A-Za-z][A-Za-z0-9_]{1,47}$/,message:'以字母开头，使用 2 至 48 位字母、数字或下划线'}]">
        <ElInput v-model.trim="draft.code" :disabled="!!role" maxlength="48" placeholder="例如：OBSERVER，保存后不可修改"/>
      </ElFormItem>
    </ElForm>
    <div class="tree-heading"><h3>功能权限</h3><span>已选 {{selected.length}} 项</span></div>
    <p class="muted">{{locked?'系统管理员为内置角色，权限只读。':'勾选操作会同时选中对应菜单。取消菜单将移除关联操作。'}}</p>
    <ElTree ref="tree" class="permission-tree" node-key="id" :data="groups" show-checkbox
      default-expand-all :inert="saving" :default-checked-keys="selected" :expand-on-click-node="false" @check="check">
      <template #default="{data}">
        <span class="permission-node"><span>{{data.label}}</span><small v-if="data.kind">{{data.kind}}</small></span>
      </template>
    </ElTree>
    <p class="muted hint">查阅档案包含档案概览和渔船列表。可见船舶仍由管辖港、自有船舶和单独授权决定。</p>
    <p v-if="!selected.length" class="warning">当前未选权限，仅拥有此角色的账号将没有可访问的业务菜单。</p>
    <template #footer>
      <p v-if="issue" role="alert" class="field-error">{{issue}}</p>
      <div class="role-footer"><span>{{role?'关联 '+role.members+' 个账号':'创建后可在用户管理中分配'}}</span>
        <ElButton :disabled="saving" @click="open=false">{{locked?'关闭':'取消'}}</ElButton>
        <ElButton v-if="!locked" type="primary" :loading="saving" @click="save">{{role?'保存修改':'创建角色'}}</ElButton>
      </div>
    </template>
  </ElDrawer>
</template>
<style scoped>
.tree-heading,.permission-node,.role-footer{display:flex;align-items:center;justify-content:space-between}
.tree-heading{margin-top:26px;margin-bottom:8px}
.tree-heading span{color:var(--fish-action)}
.permission-tree{border:1px solid var(--fish-line);border-radius:8px;padding:6px 10px}
.permission-tree :deep(.el-tree-node__content){height:38px}
.permission-node{flex:1;padding-right:12px}
.permission-node small,.role-footer span{color:var(--fish-muted);font-size:13px}
.role-footer span{margin-right:auto}
.hint{margin:14px 0;line-height:1.65}
.warning{color:var(--fish-warn)}
</style>

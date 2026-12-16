<script setup lang="ts">
import {onMounted,ref} from 'vue'
import {ElButton,ElInput,ElSelect,ElOption,ElDrawer} from 'element-plus'
import {Plus,Search} from '@element-plus/icons-vue'
import {useSession} from '../session'
import {usePage,useCatalog,names,time,type Account} from './access'
import UserForm from './UserForm.vue'
import Pager from './Pager.vue'
const auth=useSession()
const {catalog,problem,refresh}=useCatalog()
const {rows,total,page,size,loading,error,load,search,resize}=usePage<Account>('/access/users')
const keyword=ref(''),role=ref(''),enabled=ref('')
const form=ref<InstanceType<typeof UserForm>>(),detail=ref<Account>()
const showDetail=ref(false)
function query(){return search({keyword:keyword.value.trim(),role:role.value,enabled:enabled.value})}
function reset(){keyword.value=role.value=enabled.value='';return query()}
function protectedUser(u:Account){
  return u.id===auth.user?.id||catalog.value.roles.some(r=>r.code==='ADMIN'&&u.roles.includes(r.id))
}
function inspect(u:Account){detail.value=u;showDetail.value=true}
function saved(created:boolean){if(created)reset();else load()}
function reload(){return Promise.all([refresh(),load()])}
onMounted(reload)
</script>
<template>
  <main class="fleet">
    <div class="iam-title"><h2>用户管理</h2>
      <ElButton type="primary" :icon="Plus" :disabled="loading||!!problem" @click="form?.edit()">新增用户</ElButton>
    </div>
    <section class="panel">
      <form class="filters" @submit.prevent="query">
        <ElInput v-model="keyword" clearable :prefix-icon="Search" placeholder="搜索账号、姓名或机构" aria-label="搜索用户"/>
        <ElSelect v-model="role" clearable placeholder="全部角色" aria-label="筛选角色" value-on-clear="">
          <ElOption v-for="r in catalog.roles" :key="r.id" :value="r.id" :label="r.name"/>
        </ElSelect>
        <ElSelect v-model="enabled" clearable placeholder="全部状态" aria-label="筛选状态" value-on-clear="">
          <ElOption label="启用" value="true"/><ElOption label="停用" value="false"/>
        </ElSelect>
        <ElButton type="primary" native-type="submit" :loading="loading">查询</ElButton>
        <ElButton @click="reset">重置</ElButton>
      </form>
      <p v-if="problem||error" role="alert">{{problem||error}} <ElButton link @click="reload">重试</ElButton></p>
      <div v-else class="access-grid">
        <table class="iam-list"><thead><tr><th>姓名 / 账号</th><th>机构</th><th>角色</th><th>管辖港</th><th>状态</th><th>操作</th></tr></thead>
          <tbody><tr v-for="u in rows" :key="u.id">
            <td data-label="姓名/账号"><b>{{u.name}}</b><br><span class="muted">{{u.login}}</span></td><td data-label="机构">{{u.org}}</td>
            <td data-label="角色">{{names(catalog.roles,u.roles)}}</td><td data-label="管辖港">{{names(catalog.ports,u.ports)}}</td>
            <td data-label="状态"><span class="fish-status" :class="{ACTIVE:u.enabled}">{{u.enabled?'启用':'停用'}}</span>
              <small v-if="!u.initialized" class="uninitialized">密码未初始化</small></td>
            <td data-label="操作"><ElButton link type="primary" @click="inspect(u)">详情</ElButton>
              <template v-if="!protectedUser(u)">
                <ElButton link type="primary" @click="form?.edit(u)">编辑</ElButton>
                <ElButton link type="primary" @click="form?.edit(u,true)">重置密码</ElButton>
              </template><span v-else class="muted"> · 受保护</span>
            </td>
          </tr></tbody>
        </table>
        <p v-if="!rows.length">{{loading?'正在加载…':'没有匹配的用户'}}</p>
      </div>
      <Pager v-if="!error&&!problem" v-bind="{total,page,size,loading}" @page="load" @resize="resize"/>
    </section>
    <UserForm ref="form" :catalog="catalog" @saved="saved"/>
    <ElDrawer v-model="showDetail" title="用户详情" size="min(100%,440px)">
      <dl v-if="detail">
        <dt>账号</dt><dd>{{detail.login}}</dd><dt>姓名</dt><dd>{{detail.name}}</dd>
        <dt>所属机构</dt><dd>{{detail.org}}</dd><dt>角色</dt><dd>{{names(catalog.roles,detail.roles)}}</dd>
        <dt>管辖港</dt><dd>{{names(catalog.ports,detail.ports)}}</dd>
        <dt>状态</dt><dd>{{detail.enabled?'启用':'停用'}}</dd>
        <dt>密码状态</dt><dd>{{detail.initialized?'已设置':'未初始化，请先重置密码'}}</dd>
        <dt>创建时间</dt><dd>{{time(detail.created)}}</dd><dt>最近登录</dt><dd>{{time(detail.lastLogin)}}</dd>
      </dl>
    </ElDrawer>
  </main>
</template>
<style scoped>
.uninitialized{display:block;margin-top:6px;color:var(--fish-warn)}
table{min-width:810px}
</style>

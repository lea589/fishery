<script setup lang="ts">
import {ref,computed,onMounted} from 'vue'
import {useRoute} from 'vue-router'
import {ElButton,ElInput,ElSelect,ElOption,ElTooltip} from 'element-plus'
import {Search,Plus} from '@element-plus/icons-vue'
import {useSession} from '../session'
import {usePage,type OrgOption} from './access'
import {paths,useRemoval,type Port} from './directory'
import DirectoryForm from './DirectoryForm.vue'
import Pager from './Pager.vue'

const auth=useSession()
const writable=computed(()=>auth.user?.permissions.includes('directory:port:write'))
const form=ref<InstanceType<typeof DirectoryForm>>()
const orgs=ref<OrgOption[]>([])
const options=computed(()=>paths(orgs.value))
const labels=computed(()=>new Map(options.value.map(o=>[o.id,o.label])))
const keyword=ref(''),orgId=ref(String(useRoute().query.orgId||''))
const {rows,total,page,size,loading,error,load,search,resize}=usePage<Port,{orgs:OrgOption[]}>('/access/ports',data=>orgs.value=data.orgs)
function query(){return search({keyword:keyword.value.trim(),orgId:orgId.value})}
function reset(){keyword.value='';orgId.value='';return query()}
const remove=useRemoval(()=>load())
onMounted(query)
</script>
<template>
  <main class="fleet">
    <div class="iam-title"><h2>港口管理</h2>
      <ElButton v-if="writable" type="primary" :icon="Plus" :disabled="loading||!!error" @click="form?.show(undefined,orgId)">新增港口</ElButton>
    </div>
    <section class="panel">
      <form class="filters" @submit.prevent="query">
        <ElInput v-model="keyword" clearable :prefix-icon="Search" aria-label="搜索港口" placeholder="搜索港口名称或编码"/>
        <ElSelect v-model="orgId" filterable clearable value-on-clear="" aria-label="筛选主管机构" placeholder="全部主管机构" style="width:260px">
          <ElOption v-for="o in options" :key="o.id" :label="o.label" :value="o.id"/>
        </ElSelect>
        <ElButton type="primary" :loading="loading" native-type="submit">查询</ElButton>
        <ElButton @click="reset">重置</ElButton>
      </form>
      <p v-if="error" role="alert">{{error}} <ElButton link @click="reset">重新加载</ElButton></p>
      <div v-else class="access-grid">
        <table>
          <thead><tr><th>港口名称</th><th>港口编码</th><th>主管机构</th><th>授权账号</th><th>监管船舶</th><th>船籍登记</th><th v-if="writable">操作</th></tr></thead>
          <tbody>
            <tr v-for="port in rows" :key="port.id">
              <td><b>{{port.name}}</b></td><td>{{port.code}}</td><td>{{labels.get(port.orgId)}}</td>
              <td>{{port.accounts}} 人</td><td>{{port.vessels}} 艘</td><td>{{port.registries}} 艘</td>
              <td v-if="writable">
                <ElButton link type="primary" @click="form?.show(port)">编辑</ElButton>
                <ElTooltip :disabled="!(port.accounts||port.vessels||port.registries)" content="仍有关联账号或船舶，不能删除">
                  <span class="remove"><ElButton link type="danger" :disabled="!!(port.accounts||port.vessels||port.registries)" @click="remove(port)">删除</ElButton></span>
                </ElTooltip>
              </td>
            </tr>
          </tbody>
        </table>
        <p v-if="!rows.length">{{loading?'正在加载…':'没有匹配的港口'}}</p>
      </div>
      <Pager v-if="!error" v-bind="{total,page,size,loading}" @page="load" @resize="resize"/>
    </section>
    <DirectoryForm v-if="writable" ref="form" kind="ports" :orgs="orgs" @saved="reset"/>
  </main>
</template>
<style scoped>
table{min-width:850px}
.remove{margin-left:14px}
th:last-child{width:130px}
</style>

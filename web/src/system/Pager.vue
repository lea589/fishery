<script setup lang="ts">
import {ElPagination} from 'element-plus'
defineProps<{total:number;page:number;size:number;loading:boolean}>()
defineEmits<{page:[value:number];resize:[value:number]}>()
</script>
<template>
  <footer v-if="total" class="iam-pager">
    <span>共 {{total}} 条</span>
    <ElPagination size="small" background :disabled="loading" :total="total" :current-page="page" :page-size="size"
      layout="sizes, prev, pager, next" :pager-count="5" :page-sizes="[10,20,50]"
      @update:current-page="$emit('page',$event)" @update:page-size="$emit('resize',$event)"/>
  </footer>
</template>
<style scoped>
.iam-pager{gap:6px}
.iam-pager :deep(.el-pagination){flex-wrap:wrap;row-gap:6px}
</style>

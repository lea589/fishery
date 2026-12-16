<script setup lang="ts">
import {ref,onMounted,onBeforeUnmount,watch} from 'vue'
import {init,use,type ECharts} from 'echarts/core'
import {BarChart,LineChart,PieChart} from 'echarts/charts'
import {GridComponent,TooltipComponent,LegendComponent} from 'echarts/components'
import {CanvasRenderer} from 'echarts/renderers'
use([BarChart,LineChart,PieChart,GridComponent,TooltipComponent,LegendComponent,CanvasRenderer])
const props=defineProps<{option:Record<string,unknown>;summary:string}>()
const host=ref<HTMLDivElement>()
let chart:ECharts|undefined
const observer=new ResizeObserver(()=>chart?.resize())
onMounted(()=>{
  chart=init(host.value!)
  chart.setOption(props.option)
  observer.observe(host.value!)
})
watch(()=>props.option,value=>chart?.setOption(value,true))
onBeforeUnmount(()=>{observer.disconnect();chart?.dispose()})
</script>
<template><div ref="host" class="chart" role="img" :aria-label="summary"/></template>
<style scoped>.chart{width:100%;height:212px}</style>

export interface Series{name:string;value:number}
export interface Month{month:string;total:number;passed:number;violations:number}
export interface Count{total:number;passed:number;vessels:number}
export const labels={FLEET:'在册船舶',CERT:'证照分布',PASS:'出海合规率',BOUNDARY:'作业区越界',OFFLINE:'失联事件',RESPONSE:'按时响应率',VIOLATION:'违规记录'}
export type Metric=keyof typeof labels
export interface Summary{
  simulated:boolean;counts:Record<Metric,Count>;refresh:string;ports:Series[];operations:Series[];certificates:Series[]
  dates:Series[];hours:Series[];months:Month[]
}
export interface Item{id:string;number:string;name:string;port:string;operation:string;date:string;subject:string;result:string}
export const rate=(n:number,total:number)=>total?Number((100*n/total).toFixed(1)):null
export const textSummary=(data:Series[])=>data.map(d=>d.name+' '+d.value).join('，')
const colors=['#1764bf','#07847c','#e19935','#6366af','#73a9d9','#a75a75','#617488']
const risk:Record<string,string>={'缺证':'#74869b','过期':'#cc4545','紧急':'#ea802e','临期':'#e2b73c','正常':'#07847c'}
const base={color:colors,animationDuration:300,tooltip:{renderMode:'richText',confine:true}}
export function ring(data:Series[]){
  return {...base,legend:{orient:'vertical',right:'4%',top:'middle',type:'scroll',icon:'circle',
    formatter:(name:string)=>name+'    '+data.find(d=>d.name===name)?.value},
    series:[{type:'pie',radius:['54%','81%'],center:['28%','50%'],label:{show:true,position:'center',fontSize:15,fontWeight:600,color:'#354f69',formatter:()=>data.reduce((sum,d)=>sum+d.value,0)+' 项'},
      data:data.map((d,i)=>({...d,itemStyle:{color:risk[d.name]||colors[i%colors.length]}}))}]}
}
export function bars(data:Series[]){
  return {...base,grid:{left:38,top:26,right:20,bottom:38},
    xAxis:{type:'category',data:data.map(d=>d.name),axisLabel:{width:82,overflow:'truncate'}},
    yAxis:{type:'value',minInterval:1,splitLine:{lineStyle:{color:'#edf1f5'}}},
    series:[{type:'bar',barMaxWidth:34,itemStyle:{borderRadius:[4,4,0,0]},label:{show:true,position:'top'},data:data.map(d=>d.value)}]}
}
export function trend(months:Month[]){
  return {...base,tooltip:{...base.tooltip,trigger:'axis'},legend:{top:0},grid:{left:36,right:50,top:42,bottom:28},
    xAxis:{type:'category',data:months.map(m=>m.month)},
    yAxis:[{type:'value',minInterval:1},{type:'value',min:0,max:100,axisLabel:{formatter:'{value}%'}}],
    series:[{name:'违规（起）',type:'bar',barMaxWidth:25,data:months.map(m=>m.violations)},
      {name:'首次合规率（%）',type:'line',yAxisIndex:1,symbolSize:8,data:months.map(m=>rate(m.passed,m.total))}]}
}

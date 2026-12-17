<script setup lang="ts">
import type {} from '@amap/amap-jsapi-types'
import {onMounted,onBeforeUnmount,ref,watch} from 'vue'
import * as loader from '@amap/amap-jsapi-loader'
import {useSession} from './session'

type Coord=[number,number]
type Point={lon:number;lat:number;heading?:number}
const props=defineProps<{
  selected:number
  track:Point[]
  cursor:number
  ships:{id:number;vessel_no:string;lon:number|null;lat:number;risks:number}[]
  areas:{paths:Coord[][];a:{name:string;kind:string;revision:number}}[]
  colors:Record<string,string>
}>()
const emit=defineEmits<{choose:[number];status:[string]}>()
const session=useSession(),container=ref<HTMLDivElement>(),satellite=ref(false),ready=ref(false)
const cache=new Map<string,Coord>()
let map:AMap.Map|undefined,version=0,fit=true,disposed=false
let path:AMap.Polyline|undefined,boat:AMap.Marker|undefined,route:Coord[]=[]
let timer=0,rendering=false,pending=false,loaded=false
function fail(message='高德加载失败'){
  if(disposed)return
  disposed=true
  window.clearTimeout(timer)
  map?.destroy()
  map=undefined
  emit('status',message)
}
function offline(){fail('网络离线')}
onBeforeUnmount(()=>{
  disposed=true
  clearTimeout(timer)
  window.removeEventListener('offline',offline)
  map?.destroy()
  map=undefined
})
function convert(chunk:Coord[]){
  return new Promise<void>((resolve,reject)=>{
    const timeout=window.setTimeout(reject,8500)
    AMap.convertFrom(chunk,'gps',(status:string,result:{locations?:AMap.LngLat[]})=>{
      clearTimeout(timeout)
      const locations=result?.locations
      if(status!=='complete'||!Array.isArray(locations)||locations.length!==chunk.length)return reject()
      for(const [i,p] of locations.entries()){
        const x=p?.getLng?.(),y=p?.getLat?.()
        if(!Number.isFinite(x)||!Number.isFinite(y))return reject()
        cache.set(String(chunk[i]),[x,y])
      }
      resolve()
    })
  })
}
function marker(position:Coord,heading:number,color:string,title:string){
  const el=document.createElement('div')
  el.className='vessel-marker'
  el.style.background=color
  el.style.transform='rotate('+heading+'deg)'
  return new AMap.Marker({position,content:el,anchor:'center',title})
}
function move(){
  const end=props.cursor
  const position=route[end]
  if(!map||!position||!boat||!path)return
  path.setPath(route.slice(0,end+1))
  boat.setPosition(position)
  const icon=boat.getContent()
  if(icon instanceof HTMLElement)icon.style.transform='rotate('+(props.track[end]?.heading||0)+'deg)'
  if(!map.getBounds().contains(position))map.setFitView(undefined,true,[40,40,40,40],13)
}
function requestDraw(){
  if(!loaded||disposed)return
  if(rendering){pending=true;return}
  rendering=true
  void draw().finally(()=>{
    rendering=false
    if(pending){pending=false;requestDraw()}
  })
}
async function draw(){
  if(!map)return
  const token=++version
  const {ships,track,areas}=props
  const gps=({lon,lat}:Point):Coord=>[lon,lat]
  const all=[...track.map(gps),...ships.map(s=>[s.lon!,s.lat] as Coord),...areas.flatMap(a=>a.paths.flat())]
  const missing=[...new Map(all.filter(c=>!cache.has(String(c))).map(c=>[String(c),c])).values()]
  try{
    for(let i=0;i<missing.length;i+=40){
      await convert(missing.slice(i,i+40))
      if(token!==version||disposed)return
    }
    const gcj=(p:Coord)=>cache.get(String(p))!
    map.clearMap()
    const overlays:(AMap.Polygon|AMap.Polyline|AMap.Marker)[]=[]
    for(const {a,paths} of areas){
      const color=props.colors[a.kind]||'#087761'
      const rings=paths.map(r=>r.map(gcj))
      if(!rings[0]?.length)continue
      // The published declarations omit the Polygon options constructor.
      const Polygon=AMap.Polygon as new(options:Partial<AMap.PolygonOptions>)=>AMap.Polygon
      overlays.push(a.kind==='COAST'?new AMap.Polyline({path:rings[0],strokeColor:color,strokeWeight:3}):
        new Polygon({path:rings,strokeColor:color,strokeWeight:2,fillColor:color,fillOpacity:.18}))
      const label=document.createElement('span')
      label.className='fence-label'
      label.textContent=a.name+' V'+a.revision
      label.style.color=color
      overlays.push(new AMap.Marker({position:rings[0][0],content:label,anchor:'bottom-left'}))
    }
    for(const ship of ships){
      if(ship.id===props.selected&&track.length)continue
      const pin=marker(gcj([ship.lon!,ship.lat]),0,ship.risks?'#b63221':'#167caa',ship.vessel_no)
      pin.on('click',()=>emit('choose',ship.id))
      overlays.push(pin)
    }
    route=track.map(p=>gcj(gps(p)))
    path=undefined;boat=undefined
    if(route.length){
      path=new AMap.Polyline({path:route,strokeColor:'#005c9c',strokeWeight:4,showDir:true})
      boat=marker(route[0],0,'#003f70','当前航次')
      overlays.push(path,boat)
    }
    if(overlays.length){
      map.add(overlays)
      if(fit||route.length===1){map.setFitView(overlays,true,[45,45,45,45],13);fit=false}
      move()
    }
    ready.value=true
    clearTimeout(timer)
    emit('status','高德地图')
  }catch{if(token===version)fail('地图或坐标转换不可用')}
}
function toggle(){
  if(!map)return
  satellite.value=!satellite.value
  map.setLayers(satellite.value?[new AMap.TileLayer.Satellite(),new AMap.TileLayer.RoadNet()]:[new AMap.TileLayer()])
}
watch(()=>props.selected,()=>{fit=true;version++;map?.clearMap();route=[]})
watch(()=>[props.track,props.ships,props.areas],requestDraw)
watch(()=>props.cursor,move)
onMounted(async()=>{
  window.addEventListener('offline',offline)
  timer=window.setTimeout(()=>fail('高德加载超时'),15000)
  try{
    const {key}=await session.api<{key:string}>('/tracking/amap')
    if(disposed)return
    if(!key)return fail('高德未配置')
    Object.assign(window,{_AMapSecurityConfig:{serviceHost:location.origin+'/api/v1/tracking/amap'}})
    try{await loader.load({key,version:'2.0'})}
    catch{
      if(!disposed&&!window.AMap)(loader as unknown as {reset?:()=>void}).reset?.()
      return fail('高德脚本不可用')
    }
    if(disposed)return
    // Check credentials even when there are no active voyages.
    await convert([[110.4,21.2]])
    if(disposed||!container.value)return
    map=new AMap.Map(container.value,{center:cache.get('110.4,21.2'),zoom:8,viewMode:'2D'})
    map.on('complete',()=>{if(!loaded){loaded=true;requestDraw()}})
  }catch{fail('高德连接或鉴权失败')}
})
</script>
<template>
  <div class="map" :class="{ready}" ref="container"></div>
  <div class="tools" v-if="ready">
    <button @click="toggle">{{satellite?'标准图':'卫星图'}}</button>
    <button @click="map?.setFitView()">全览</button>
    <button @click="map?.zoomIn()" aria-label="放大">＋</button>
    <button @click="map?.zoomOut()" aria-label="缩小">−</button>
  </div>
</template>
<style scoped>
.map{position:absolute;inset:0;opacity:0;pointer-events:none}
.map.ready{opacity:1;pointer-events:auto}
.tools{position:absolute;top:10px;right:10px;display:flex;gap:4px}
.tools button{background:white;color:#143f60;border:1px solid #afc9d8;padding:6px 9px;border-radius:5px;cursor:pointer}
.map :deep(.vessel-marker){width:23px;height:26px;clip-path:polygon(50% 0,100% 100%,50% 78%,0 100%)}
.map :deep(.fence-label){white-space:nowrap;background:#fffffff0;font-size:12px;padding:3px 5px;border-radius:3px}
</style>

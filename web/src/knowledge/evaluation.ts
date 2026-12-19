export const methods={BM25:'BM25',DENSE:'Dense',RRF:'RRF',RERANK:'RRF + 重排'}
export const labels={recall:'Recall@5',precision:'Precision@5',mrr:'MRR@5',ndcg:'NDCG@5'}
export type Metric=keyof typeof labels
export type Method=keyof typeof methods
export interface Row {id:number;title:string;region:string;total:number;status:string;created_at:string;error_text:string;completed:number}
export interface Clause {id:number;title:string;revision:number;clause:string;excerpt:string}
interface Question {question:string;gold:number[]}
export interface Dataset {title:string;region:string;questions:Question[]}
interface Summary {method:Method;scored:number;failed:number;negatives:number;empty:number;mean:Record<Metric,number>|null}
interface Hit extends Omit<Clause,'id'> {child:number;parent:number;position:number;score:number}
interface Group {method:Method;top:Hit[];parents:number[];score:Record<Metric,number>|null;error:string}
interface Item {input:Question;groups:Group[];millis:Record<string,number>;warnings:string[]}
export interface Detail {
  id:number;status:string;dataset:Dataset;items:Item[]
  references:{answer:string;source:string;urls:string[]}[]
  config:{day:string;versions:number[];datasetHash:string;corpusHash:string;protocol:string;settings:{
    collection:string;embedding:string;reranker:string;depth:number;rrfK:number;fused:number;limit:number}}
  report:{summary:Summary[];paired:number;recallGainPoints:number|null;averageMs:number;maxMs:number}|null
}

export function download(name:string,content:string,type='application/json'){
  const url=URL.createObjectURL(new Blob([content],{type:type+';charset=utf-8'}))
  const a=document.createElement('a')
  a.href=url;a.download=name;a.click()
  setTimeout(()=>URL.revokeObjectURL(url),1000)
}
export function summaryCsv(run:Detail){
  if(!run.report)return
  const rows=[['实验编号','方案','有效题','失败题','无依据题','无依据空召回',...Object.values(labels)]]
  for(const s of run.report.summary){
    rows.push([String(run.id),methods[s.method],String(s.scored),String(s.failed),String(s.negatives),String(s.empty),
      ...(Object.keys(labels) as Metric[]).map(m=>s.mean?.[m].toFixed(4)??'')])
  }
  download('evaluation-'+run.id+'.csv','\ufeff'+rows.map(row=>row.join(',')).join('\r\n'),'text/csv')
}
export function readDataset(raw:string):Dataset{
  const data=JSON.parse(raw.replace(/^\uFEFF/,'')) as Dataset
  if(typeof data?.title!=='string'||!data.title.trim()||typeof data.region!=='string'||!data.region.trim()
    ||!Array.isArray(data.questions)||!data.questions.length||data.questions.length>200)
    throw Error('请按模板填写标题、地区和 1 至 200 道问题')
  const seen=new Set<string>()
  data.questions.forEach((item,i)=>{
    if(typeof item?.question!=='string'||!item.question.trim()||item.question.trim().length>2000||seen.has(item.question.trim())
      ||!Array.isArray(item.gold)||item.gold.length>50||new Set(item.gold).size!==item.gold.length
      ||!item.gold.every(id=>Number.isSafeInteger(id)&&id>0))throw Error('请检查第 '+(i+1)+' 题的问题文本、重复项及父块编号')
    seen.add(item.question.trim())
  })
  return {title:data.title.trim(),region:data.region.trim(),questions:data.questions.map(({question,gold})=>({question:question.trim(),gold}))}
}

export interface Term{field:string;op:string;threshold:number}
export interface Rule{
  id:number;code:string;name:string;revision:number;priority:number;decision:string;guidance:string
  conditions:{types:string[];logic:string;terms:Term[];entry:string}
  chunk:number;clause:string;content:string;status:string;start:string;end:string|null;version:number
}
export interface Options{
  rules:Rule[];types:string[];entries:string[];today:string
  fields:{code:string;label:string;unit:string;max:number}[]
  ships:{id:number;name:string}[]
  clauses:{id:number;title:string;content:string}[]
}
export interface Hit{rule:Rule;outcome:string;evidence:string[]}
export interface Receipt{
  id:number
  snapshot:{ship:string;version:number;departure:string;checked:string;ruleSet:string;facts:{sources:string[]};report:{decision:string;hits:Hit[]}}
}
export const labels:Record<string,string>={DENY:'禁止出海',LIMIT:'限制出海',ALLOW:'允许出海',ERROR:'未完成核验',
  SKIP:'不适用',PASS:'通过',HIT:'命中',DRAFT:'草稿',PUBLISHED:'已发布',DISABLED:'已停用'}
export const tone=(d:string)=>d==='DENY'?'danger':d==='LIMIT'?'warning':d==='ALLOW'?'success':'info'
export const ops:Record<string,string>={LT:'<',LE:'≤',EQ:'=',GE:'≥',GT:'>'}
export const dateTime=(s:string)=>s.replace('T',' ').slice(0,19)

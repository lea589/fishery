export interface Source {title:string;region:string;revision:number;clause:string;text:string;excerpt:string;code:string;parentLocator?:string}
export interface Boat {id:number;number:string;name:string}
interface Facts {vessel:number;number:string;name:string;checked:string;sections:{topic:string;label:string;lines:string[]}[]}
export interface Scope {region:string;source:string;manual:string;warning:string}
export interface Turn {id:number;question:string;answer:string;region:string;scope?:Scope;status:string;sources:Source[]|null;notice:string;facts?:Facts;choose?:boolean}

export async function streamChat(body:object,csrf:string,signal:AbortSignal,turn:Turn,scroll:()=>void){
  const res=await fetch('/api/v1/chat/stream',{method:'POST',signal,body:JSON.stringify(body),
    headers:{'Content-Type':'application/json','X-CSRF-TOKEN':csrf,'Idempotency-Key':crypto.randomUUID()}})
  if(!res.ok||!res.body)throw Error((await res.json()).message||'发送失败，请重新登录或重试')
  const reader=res.body.pipeThrough(new TextDecoderStream()).getReader()
  let buffer=''
  try{
    for(;;){
      const part=await reader.read()
      if(part.done)throw Error('连接中断，请检查会话记录')
      buffer=(buffer+part.value).replace(/\r\n/g,'\n')
      let end
      while((end=buffer.indexOf('\n\n'))>=0){
        const lines=buffer.slice(0,end).split('\n')
        buffer=buffer.slice(end+2)
        const event=lines.find(l=>l.startsWith('event:'))?.slice(6).trim()
        if(!event)continue
        const data=JSON.parse(lines.filter(l=>l.startsWith('data:')).map(l=>l.slice(5)).join('\n'))
        if(event==='meta'){
          turn.id=data.turnId
          if(data.scope){turn.scope=data.scope;turn.region=data.scope.region}
        }
        if(event==='delta')turn.answer+=data.text
        if(event==='sources')turn.sources=data
        if(event==='facts')turn.facts=data
        if(event==='error')throw Error(data.message)
        if(event==='done'){turn.choose=data.choose;turn.notice=data.notice;turn.status='DONE';return}
        scroll()
      }
    }
  }finally{await reader.cancel()}
}

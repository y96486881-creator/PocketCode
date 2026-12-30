// Node 22+ and a local Codex CLI. Run from the workspace root with node desktop-cli.mjs [codex executable].
// No real credentials, relay, cloud model or forwarding. The local fixture only emits fixed response events.
import fs from 'node:fs';
import path from 'node:path';
import http from 'node:http';
import {spawn,spawnSync} from 'node:child_process';
import {createInterface} from 'node:readline';
import {gunzipSync,inflateSync,zstdDecompressSync} from 'node:zlib';
import {fileURLToPath} from 'node:url';
import {once} from 'node:events';
import {setTimeout as delay} from 'node:timers/promises';
const exe=process.argv[2] || 'codex';
const base=path.resolve('work/desktop-cli-check');fs.mkdirSync(base,{recursive:true});
const tmp=fs.mkdtempSync(path.join(base,'check-'));
const reportDir=fileURLToPath(new URL('../work/desktop-results/',import.meta.url));fs.mkdirSync(reportDir,{recursive:true});
const outFile=path.join(reportDir,'desktop-cli.json');
const utf8='utf8';const model='gpt-5.4'; const provider='phone';
const capture=[];let active='none';let serial=0;
const report={scope:'Desktop Codex executable against synthetic loopback SSE only. No Android or external provider assertion.',time:new Date().toISOString(),platform:process.platform,arch:process.arch,node:process.version,cli:null,strictConfig:false,requests:capture,exec:[],appServer:[],checks:{}};
function save(){fs.writeFileSync(outFile,JSON.stringify(report,null,2)+'\n');}
function safe(s){return String(s).replaceAll(tmp,'<fixture>').replaceAll('fixture-only-key','[fixture]').replace(/(?:[A-Z]:[\\/]|\/)[^\s]+/gi,'[path]').replace(/[0-9a-f]{8}-[0-9a-f-]{27,}/ig,'[id]').replace(/[\u0000-\u001f]+/g,' ').slice(0,320);}
function rootNames(obj){return obj && typeof obj==='object'?Object.keys(obj).sort():[];}
function expected(label){return 'FIXTURE_REPLY_'+label.toUpperCase();}
function ask(label){return 'Offline compatibility sample '+label+'. Please respond with one short test marker and do not use tools.';}
const srv=http.createServer(async(req,res)=>{
  if(req.method!=='POST'||req.url!=='/v1/responses'){res.writeHead(404);res.end('{}');return;}
  try {
    const chunks=[];let size=0; for await(const b of req){size+=b.length;if(size>10_000_000)throw Error('fixture input too large');chunks.push(b);}
    let buf=Buffer.concat(chunks);const codec=String(req.headers['content-encoding']||'identity');
    if(codec==='gzip')buf=gunzipSync(buf);if(codec==='deflate')buf=inflateSync(buf);if(codec==='zstd')buf=zstdDecompressSync(buf);
    const body=JSON.parse(buf.toString(utf8)); const label=active;
    const raw=JSON.stringify(body.input??'');
    capture.push({label,route:'POST /v1/responses',encoding:codec,bodyFields:rootNames(body),configuredModel:body.model===model,effort:body.reasoning?.effort??null,stream:body.stream===true,inputContainsPrompt:raw.includes(ask(label)),priorReplyPresent:raw.includes(expected(label.split('_')[0]+'_first')),tools:Array.isArray(body.tools)?body.tools.length:0});
    const idx=++serial,id='resp_fixture_'+idx,itemId='msg_fixture_'+idx,reply=expected(label);
    const message={type:'message',id:itemId,role:'assistant',status:'in_progress',content:[]};
    const response={object:'response',id,status:'in_progress',model,created_at:Math.floor(Date.now()/1000),output:[],error:null,incomplete_details:null};
    const part={type:'output_text',text:reply,annotations:[],logprobs:[]};
    const done={...message,status:'completed',content:[part]};
    const common={item_id:itemId,output_index:0,content_index:0};
    let seq=0;const send=(type,p)=>res.write('event: '+type+'\ndata: '+JSON.stringify({type,sequence_number:seq++,...p})+'\n\n');
    res.writeHead(200,{'Content-Type':'text/event-stream','Cache-Control':'no-cache'});
    send('response.created',{response});send('response.in_progress',{response});
    send('response.output_item.added',{output_index:0,item:message});send('response.content_part.added',{...common,part:{...part,text:''}});
    send('response.output_text.delta',{...common,delta:reply.slice(0,8),logprobs:[]});await delay(70);
    send('response.output_text.delta',{...common,delta:reply.slice(8),logprobs:[]});
    send('response.output_text.done',{...common,text:reply,logprobs:[]});send('response.content_part.done',{...common,part});
    send('response.output_item.done',{output_index:0,item:done});
    send('response.completed',{response:{...response,status:'completed',output:[done],usage:{input_tokens:120,input_tokens_details:{cached_tokens:0},output_tokens:7,output_tokens_details:{reasoning_tokens:0},total_tokens:127}}});res.end();
  }catch(e){report.fixtureError=safe(e.message);if(!res.headersSent)res.writeHead(400);res.end('{}');}
});
srv.listen(0,'127.0.0.1');await once(srv,'listening');const url='http://127.0.0.1:'+srv.address().port+'/v1';
function envFor(name){
 const homedir=path.join(tmp,name),cwd=path.join(homedir,'repo'),home=path.join(homedir,'profile'),temp=path.join(homedir,'tmp');
 const env={};for(const key of ['SystemRoot','WINDIR','SystemDrive','ComSpec','PATH','PATHEXT','ProgramFiles','ProgramFiles(x86)','PROCESSOR_ARCHITECTURE','LANG','LC_ALL'])if(process.env[key])env[key]=process.env[key];
 const proxy='http://127.0.0.1:1';Object.assign(env,{HOME:homedir,USERPROFILE:homedir,APPDATA:path.join(homedir,'AppData','Roaming'),LOCALAPPDATA:path.join(homedir,'AppData','Local'),TEMP:temp,TMP:temp,TMPDIR:temp,CODEX_HOME:home,CODEX_PHONE_KEY:'fixture-only-key',RUST_LOG:'codex_client::transport=trace',NO_COLOR:'1',TERM:'dumb',HTTP_PROXY:proxy,HTTPS_PROXY:proxy,ALL_PROXY:proxy,NO_PROXY:'127.0.0.1,localhost',GIT_CONFIG_NOSYSTEM:'1',GIT_CONFIG_GLOBAL:path.join(homedir,'gitconfig'),GIT_TERMINAL_PROMPT:'0'});
 for(const f of [cwd,home,temp,env.APPDATA,env.LOCALAPPDATA])fs.mkdirSync(f,{recursive:true});
 fs.writeFileSync(path.join(home,'config.toml'),['model = '+JSON.stringify(model),'model_provider = "phone"','approval_policy = "on-request"','sandbox_mode = "read-only"','web_search = "disabled"','check_for_update_on_startup = false','[analytics]','enabled = false','[shell_environment_policy]','inherit = "all"','exclude = ["CODEX_PHONE_KEY", "OPENAI_API_KEY", "CODEX_API_KEY"]','[model_providers.phone]','name = "Phone"','base_url = '+JSON.stringify(url),'env_key = "CODEX_PHONE_KEY"','wire_api = "responses"','requires_openai_auth = false','supports_websockets = false','request_max_retries = 0','stream_max_retries = 0',''].join('\n'));
 fs.writeFileSync(path.join(cwd,'AGENTS.md'),'Use only the synthetic fixture. Do not execute commands or change files.\n');
 return {env,cwd,windowsHide:true};
}
const cliEnv=envFor('exec'), appEnv=envFor('app');
const version=spawnSync(exe,['--version'],{...cliEnv,encoding:utf8,timeout:12000}); report.cli=version.stdout?.trim();
if(version.error)report.binaryError=safe(version.error.message);
const strict=spawnSync(exe,['app-server','--strict-config','--print-startup-config'],{...appEnv,encoding:utf8,timeout:16000});report.strictConfig=strict.status===0;if(strict.status!==0)report.configError=safe(strict.stderr||strict.error?.message);
const tracked=new Set();
function begin(args,env,r,onMsg){
 const child=spawn(exe,args,{...env,stdio:['pipe','pipe','pipe']});tracked.add(child);
 const lines=createInterface({input:child.stdout,crlfDelay:Infinity});let stderr='';let trace=0;
 child.stdin.on('error',()=>{});child.stderr.on('data',chunk=>{let s=chunk.toString(utf8);trace+=(s.match(/codex_client::transport/g)||[]).length;stderr=(stderr+s).slice(-6000);});
 lines.on('line',line=>{try{onMsg(JSON.parse(line));}catch(e){r.parseErrors=(r.parseErrors??0)+1;}});
 const done=new Promise(resolve=>{child.on('error',e=>{r.launchError=safe(e.message);resolve();});child.on('close',(code,signal)=>{tracked.delete(child);r.exitCode=code;r.traceTargetMentions=trace;if(signal)r.signal=signal;if(code!==0&&stderr)r.diagnostic=safe(stderr.slice(-420)); resolve();});});
 return {child,done};
}
async function cliTest(label,id,alternate=false){
 active=label;const args=['exec','--json','--skip-git-repo-check','--model',model,'--effort','high','--sandbox','read-only'];
 if(id){if(alternate)args.push('resume',id);else args.splice(0,args.length,'exec','resume','--json','--skip-git-repo-check','--model',model,'--effort','high',id);}
 args.push('-');const row={label,args:args.map(s=>s===id?'<thread-id>':s),events:[],agentMessageMatches:false,sameThread:false};report.exec.push(row);let tid='';
 const p=begin(args,cliEnv,row,m=>{
   const name=String(m.type||'');if(row.events.length<40)row.events.push({name,fields:rootNames(m),item:m.item?.type||null,itemFields:rootNames(m.item)});
   if(name==='thread.started'){tid=m.thread_id||m.threadId||'';row.sameThread=id?tid===id:!!tid;}
   if(name==='item.completed' && m.item?.type==='agent_message' && m.item.text===expected(label))row.agentMessageMatches=true;
   if(name==='error' || name==='turn.failed')row.error=safe(m.message||m.error?.message||name);
 });
 const timer=setTimeout(()=>{row.timeout=true;p.child.kill();},27000);p.child.stdin.end(ask(label));await p.done;clearTimeout(timer);
 row.passed=row.exitCode===0 && row.agentMessageMatches && row.sameThread && row.events.some(e=>e.name==='turn.completed');save();return {tid,row};
}
async function appTest(label,id){
 active=label;let tid='',next=0,deltas='',matches=false,completed=false;const callbacks=new Map(),args=['app-server','--stdio'];
 const row={label,args,rpc:[],events:[],deltaCount:0,threadMatched:false};report.appServer.push(row);
 const p=begin(args,appEnv,row,m=>{
    if('id' in m && !m.method){const cb=callbacks.get(m.id);if(cb){callbacks.delete(m.id);cb(m);}return;}
    if(m.method && 'id' in m){write({id:m.id,error:{code:-32601,message:'Fixture supports no server tools'}});return;}
    if(m.method==='item/agentMessage/delta'){row.deltaCount++;deltas+=m.params?.delta||'';}
    if(m.method==='item/completed' && m.params?.item?.type==='agentMessage')matches=m.params.item.text===expected(label);
    if(m.method==='turn/completed'){row.terminal=m.params?.turn?.status;completed=true;}
    if(m.method==='error')row.error=safe(m.params?.error?.message||'error');
    if(m.method&&row.events.length<60)row.events.push(m.method);
 });
 const write=m=>p.child.stdin.write(JSON.stringify(m)+'\n');
 function rpc(method,params){const rid=++next;row.rpc.push(method);return new Promise((resolve,reject)=>{
   const timer=setTimeout(()=>{callbacks.delete(rid);reject(Error('timeout '+method));},13000);
   callbacks.set(rid,m=>{clearTimeout(timer);if(m.error)reject(Error(method+' '+m.error.code+' '+safe(m.error.message)));else resolve(m.result);});write({id:rid,method,params});
 });}
 try{
  await rpc('initialize',{clientInfo:{name:'android_cli_fixture',title:'Android CLI fixture',version:'1.0.0'},capabilities:{experimentalApi:true,requiredHumanApproval:true,explicitGatewayOauth:true}});write({method:'initialized'});
  const t=id?await rpc('thread/resume',{threadId:id}):await rpc('thread/start',{cwd:appEnv.cwd,approvalPolicy:'on-request',approvalsReviewer:'user',sandbox:'read-only',ephemeral:false,model,modelProvider:provider});
  tid=t.thread?.id||'';row.threadMatched=id?tid===id:!!tid;row.modelConfigured=t.model===model;row.providerConfigured=t.modelProvider===provider;row.snapshotTurns=t.thread?.turns?.length??0;
  if(id)row.previousTurnReadable=JSON.stringify(t.thread?.turns||[]).includes(expected('app_first'));
  const turn=await rpc('turn/start',{threadId:tid,input:[{type:'text',text:ask(label),text_elements:[]}],effort:'high'});row.startStatus=turn.turn?.status;
  for(let i=0;i<350&&!completed && p.child.exitCode===null;i++)await delay(60);
  row.deltasMatch=deltas===expected(label);row.agentMessageMatches=matches;
  const snapshot=await rpc('thread/read',{threadId:tid,includeTurns:true});row.readTurns=snapshot.thread?.turns?.length??0;row.readContainsReply=JSON.stringify(snapshot.thread?.turns||[]).includes(expected(label));
  const list=await rpc('thread/list',{limit:20,cwd:appEnv.cwd});row.listContainsThread=(list.data||[]).some(x=>x.id===tid);
  row.passed=row.threadMatched && matches && row.deltasMatch && row.startStatus==='inProgress'&&row.terminal==='completed'&&row.readContainsReply&&(!id||row.previousTurnReadable);
 }catch(e){row.error=safe(e.message);row.passed=false;}
 finally{p.child.stdin.end();const end=setTimeout(()=>p.child.kill(),3500);await p.done;clearTimeout(end);save();}
 return tid;
}
try{
 const first=await cliTest('exec_first');
 if(first.tid){const second=await cliTest('exec_resume',first.tid);if(!second.row.passed && second.row.events.length===0&&!capture.some(c=>c.label==='exec_resume'))await cliTest('exec_resume',first.tid,true);}
 const tid=await appTest('app_first');if(tid)await appTest('app_resume',tid);
 for(const name of ['exec_first','exec_resume','app_first','app_resume'])report.checks[name]=[...report.exec,...report.appServer].some(t=>t.label===name&&t.passed);
 report.checks.directFixtureRequests=capture.length===4&&capture.every(e=>e.configuredModel&&e.stream&&e.effort==='high'&&e.inputContainsPrompt);
 report.checks.priorReplyInBothResumes=['exec_resume','app_resume'].every(name=>capture.some(c=>c.label===name&&c.priorReplyPresent));
 report.checks.strictConfig=report.strictConfig;report.passed=Object.values(report.checks).every(Boolean);
}catch(e){report.runnerError=safe(e.message);report.passed=false;}
finally{for(const c of tracked)c.kill();srv.closeAllConnections();srv.close();save();console.log(JSON.stringify(report,null,2));process.exitCode=report.passed?0:1;}

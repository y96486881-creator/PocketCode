// Node 22+ and a local Codex CLI. Run from the workspace root with node desktop-harness.mjs [codex executable].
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
const tmp=fs.mkdtempSync(path.join(base,'harness-'));
const reportDir=fileURLToPath(new URL('../work/desktop-results/',import.meta.url));fs.mkdirSync(reportDir,{recursive:true});
const outFile=path.join(reportDir,'desktop-harness.json');
const utf8='utf8';const model='gpt-5.4'; const provider='phone';
const capture=[];let active='none';let serial=0;
const report={scope:'Desktop Codex executable against synthetic loopback SSE only. No Android or external provider assertion.',time:new Date().toISOString(),platform:process.platform,arch:process.arch,node:process.version,cli:null,strictConfig:false,requests:capture,exec:[],appServer:[],checks:{}};
function save(){fs.writeFileSync(outFile,JSON.stringify(report,null,2)+'\n');}
function safe(s){return String(s).replaceAll(tmp,'<fixture>').replaceAll('fixture-only-key','[fixture]').replace(/(?:[A-Z]:[\\/]|\/)[^\s]+/gi,'[path]').replace(/[0-9a-f]{8}-[0-9a-f-]{27,}/ig,'[id]').replace(/[\u0000-\u001f]+/g,' ').slice(0,320);}
function rootNames(obj){return obj && typeof obj==='object'?Object.keys(obj).sort():[];}
function expected(label){return 'FIXTURE_REPLY_'+label.toUpperCase();}
function ask(label){return 'Offline local fixture '+label+'. Use only the requested fixed actions within the test repository. Never use external services.';}
// The two-file patch is routed through a native apply_patch descriptor where present,
// or through Codex's documented shell patch handling when only exec_command is advertised.
// One-time fixture decisions accept exactly the two predefined edits and the local qa.mjs command.
// The synthetic service only listens on loopback and never forwards its requests.

report.note='The deterministic synthetic responder chooses every tool and argument. This is an integration test of the installed CLI, not a model benchmark or a provider test.';
report.settings={allow_login_shell:false,features:{code_mode_host:false,code_mode:false,code_mode_only:false,shell_snapshot:false,daemon_auto_start:false},sandbox:'workspace-write',approvalPolicy:{exec:'never',app:'on-request'}};
const instruction='Fixture repository directive SAPPHIRE_ORCHARD_428. Only operate within this tiny test repository. No external operations.';
const stage1='*** Begin Patch\n*** Update File: title.txt\n@@\n-First title\n+Second title\n*** Update File: summary.txt\n@@\n-First summary\n+Second summary\n*** End Patch\n';
const stage2='*** Begin Patch\n*** Update File: arithmetic.mjs\n@@\n-export function add(a,b){return a-b;}\n+export function add(a,b){return a+b;}\n*** End Patch\n';
const longText=Array.from({length:750},(_,i)=>'Fixture log record '+i+' branch '+(i%13)+' completed sample.').join('\n')+'\nFINAL_LOG_MARKER_412';
const count=new Map();const toolList={};
const autoThreshold=18000;
function callTool(tools,name,payload){
 const t=tools.find(t=>t.name===name);if(!t){if(name==='apply_patch')return callTool(tools,'exec_command',{cmd:"apply_patch <<'PATCH'\n"+payload+"PATCH",login:false,yield_time_ms:4000});return null;}
 if(name==='apply_patch'&&t.type==='custom')return {type:'custom_tool_call',name,input:payload};
 if(name==='apply_patch'){const k=Object.keys(t.parameters?.properties||{}).find(x=>['patch','input'].includes(x))||'input';payload={[k]:payload};}
 return {type:'function_call',name,arguments:JSON.stringify(payload)};
}
function runTest(tools){
 const quoted=process.platform==='win32'?"& '"+process.execPath.replaceAll("'","''")+"' qa.mjs":"'"+process.execPath.replaceAll("'","'\\''")+"' qa.mjs";
 return callTool(tools,'exec_command',{cmd:quoted,login:false,max_output_tokens:500,yield_time_ms:3000}) || callTool(tools,'shell_command',{command:quoted,login:false,timeout_ms:10000}) || callTool(tools,'shell',{command:[process.execPath,'qa.mjs'],timeout_ms:10000});
}
function scripted(label,index,tools,raw){
 if(label==='agent_isolation'&&index===1&&tools.some(t=>t.name==='multi_agent_v1'&&(t.tools||[]).some(z=>z.name==='spawn_agent')))return {type:'function_call',namespace:'multi_agent_v1',name:'spawn_agent',arguments:JSON.stringify({fork_context:false,message:'CHILD_ONLY_TASK_523. Reply to this synthetic request without tools.'})};
 if(label.endsWith('_patch')&&index===1)return callTool(tools,'apply_patch',stage1);
 if(label.endsWith('_repair')){
  if(index===1||index===3)return runTest(tools);
  if(index===2&&raw.includes('BUG_OBSERVED_421'))return callTool(tools,'apply_patch',stage2);
 }
 return null;
}
const srv=http.createServer(async(req,res)=>{
  if(req.method!=='POST'||req.url!=='/v1/responses'){res.writeHead(404);res.end('{}');return;}
  try {
    const chunks=[];let size=0; for await(const b of req){size+=b.length;if(size>10_000_000)throw Error('fixture input too large');chunks.push(b);}
    let buf=Buffer.concat(chunks);const codec=String(req.headers['content-encoding']||'identity');
    if(codec==='gzip')buf=gunzipSync(buf);if(codec==='deflate')buf=inflateSync(buf);if(codec==='zstd')buf=zstdDecompressSync(buf);
    const body=JSON.parse(buf.toString(utf8)); const label=active;
    const raw=JSON.stringify(body.input??'');
    const index=(count.get(label)||0)+1;count.set(label,index);
    const tools=body.tools||[];for(const t of tools){if(t.name&&!toolList[t.name])toolList[t.name]={kind:t.type,fields:rootNames(t.parameters?.properties)};}
    if(index===1 && label==='app_patch'){report.requestedTools=tools.map(t=>({name:t.name,hasApplyPatchDescription:JSON.stringify(t).includes('apply_patch'),nestedNames:(t.tools||[]).map(s=>s.name)}));}
    if(index===1&&label==='app_patch')report.spawnOffered=!!(tools.find(t=>t.name==='multi_agent_v1')?.tools||[]).find(s=>s.name==='spawn_agent');
    const trigger=scripted(label,index,tools,raw);const last=(Array.isArray(body.input)?[...body.input]:[]).reverse().find(item=>['custom_tool_call_output','function_call_output'].includes(item.type));
    const isolatedRequest=label==='agent_isolation'&&Array.isArray(body.input)&&body.input.some(it=>it.type==='message'&&it.role==='user'&&JSON.stringify(it).includes('CHILD_ONLY_TASK_523'));
    const entry={label,index,declaredModel:body.model===model,effort:body.reasoning?.effort||null,stream:body.stream===true,repoInstruction:raw.includes('SAPPHIRE_ORCHARD_428'),toolScheduled:trigger?.name||null,hadPriorReply:raw.includes(expected(label.split('_')[0]+'_patch')),longLog:raw.includes('FINAL_LOG_MARKER_412'),isolationSecret:raw.includes('FRESH_THREAD_PRIVATE_VALUE_739'),priorTool:last?.type||null};
    if(label==='agent_isolation'){entry.child=isolatedRequest;entry.parentContext=raw.includes('PARENT_PRIVATE_ONLY_921');entry.childPrompt=raw.includes('CHILD_ONLY_TASK_523');entry.nestedHistory=raw.includes('FIXTURE_REPLY_AGENT_CHILD');}
    if(last){const str=JSON.stringify(last.output);entry.priorToolTextBytes=Buffer.byteLength(str);entry.toolSawFailure=str.includes('BUG_OBSERVED_421');entry.toolSawPass=str.includes('BUG_FIXED_741');entry.toolReportedPatch=/successfully|Success[.]|Updated|success|patched/.test(str);if(label!=='agent_isolation'&&!entry.toolSawFailure&&!entry.toolSawPass&&!entry.toolReportedPatch)entry.fixtureFailure=str.includes('blocked by policy')?'command blocked by policy':str.includes('read-only sandbox')?'patch blocked by read-only sandbox':str.includes('rejected by user')?'fixture declined request':'other tool response';}
    capture.push(entry);
    const idx=++serial,id='resp_fixture_'+idx,itemId='msg_fixture_'+idx,reply=(label==='long_answer'||(label==='auto_long'&&index===1))?longText:isolatedRequest?expected('agent_child'):expected(label);
    const message={type:'message',id:itemId,role:'assistant',status:'in_progress',content:[]};
    const response={object:'response',id,status:'in_progress',model,created_at:Math.floor(Date.now()/1000),output:[],error:null,incomplete_details:null};
    const part={type:'output_text',text:reply,annotations:[],logprobs:[]};
    const done={...message,status:'completed',content:[part]};
    const common={item_id:itemId,output_index:0,content_index:0};
    let seq=0;const send=(type,p)=>res.write('event: '+type+'\ndata: '+JSON.stringify({type,sequence_number:seq++,...p})+'\n\n');
    res.writeHead(200,{'Content-Type':'text/event-stream','Cache-Control':'no-cache'});
    send('response.created',{response});send('response.in_progress',{response});
    if(trigger){
      const obj={...trigger,id:'item_fixture_'+idx,call_id:'call_fixture_'+idx,status:'completed'};
      const entry={...obj,status:'in_progress'};if(obj.arguments)entry.arguments='';if(obj.input)entry.input='';
      send('response.output_item.added',{output_index:0,item:entry});
      send('response.output_item.done',{output_index:0,item:obj});
      send('response.completed',{response:{...response,status:'completed',output:[obj],usage:{input_tokens:120,input_tokens_details:{cached_tokens:0},output_tokens:11,output_tokens_details:{reasoning_tokens:0},total_tokens:131}}});res.end();return;
    }
    send('response.output_item.added',{output_index:0,item:message});send('response.content_part.added',{...common,part:{...part,text:''}});
    send('response.output_text.delta',{...common,delta:reply.slice(0,8),logprobs:[]});await delay(70);
    send('response.output_text.delta',{...common,delta:reply.slice(8),logprobs:[]});
    send('response.output_text.done',{...common,text:reply,logprobs:[]});send('response.content_part.done',{...common,part});
    send('response.output_item.done',{output_index:0,item:done});
    send('response.completed',{response:{...response,status:'completed',output:[done],usage:{input_tokens:label==='auto_long'&&index===1?19000:120,input_tokens_details:{cached_tokens:0},output_tokens:7,output_tokens_details:{reasoning_tokens:0},total_tokens:label==='auto_long'&&index===1?19007:127}}});res.end();
  }catch(e){report.fixtureError=safe(e.stack||e.message);if(!res.headersSent)res.writeHead(400);res.end('{}');}
});
srv.listen(0,'127.0.0.1');await once(srv,'listening');const url='http://127.0.0.1:'+srv.address().port+'/v1';
function envFor(name){
 const homedir=path.join(tmp,name),cwd=path.join(homedir,'repo'),home=path.join(homedir,'profile'),temp=path.join(homedir,'tmp');
 const env={};for(const key of ['SystemRoot','WINDIR','SystemDrive','ComSpec','PATH','PATHEXT','ProgramFiles','ProgramFiles(x86)','PROCESSOR_ARCHITECTURE','LANG','LC_ALL'])if(process.env[key])env[key]=process.env[key];
 const proxy='http://127.0.0.1:1';Object.assign(env,{HOME:homedir,USERPROFILE:homedir,APPDATA:path.join(homedir,'AppData','Roaming'),LOCALAPPDATA:path.join(homedir,'AppData','Local'),TEMP:temp,TMP:temp,TMPDIR:temp,CODEX_HOME:home,CODEX_PHONE_KEY:'fixture-only-key',RUST_LOG:'codex_client::transport=trace',NO_COLOR:'1',TERM:'dumb',HTTP_PROXY:proxy,HTTPS_PROXY:proxy,ALL_PROXY:proxy,NO_PROXY:'127.0.0.1,localhost',GIT_CONFIG_NOSYSTEM:'1',GIT_CONFIG_GLOBAL:path.join(homedir,'gitconfig'),GIT_TERMINAL_PROMPT:'0'});
 for(const f of [cwd,home,temp,env.APPDATA,env.LOCALAPPDATA])fs.mkdirSync(f,{recursive:true});
 fs.writeFileSync(path.join(home,'config.toml'),['model = '+JSON.stringify(model),'model_provider = "phone"','approval_policy = '+JSON.stringify(name==='app'?'on-request':'never'),'sandbox_mode = "workspace-write"','model_reasoning_effort = "high"','allow_login_shell = false','web_search = "disabled"','check_for_update_on_startup = false','[features]','code_mode_host = false','code_mode = false','code_mode_only = false','shell_snapshot = false','daemon_auto_start = false','[analytics]','enabled = false','[shell_environment_policy]','inherit = "all"','exclude = ["CODEX_PHONE_KEY", "OPENAI_API_KEY", "CODEX_API_KEY"]','[model_providers.phone]','name = "Phone"','base_url = '+JSON.stringify(url),'env_key = "CODEX_PHONE_KEY"','wire_api = "responses"','requires_openai_auth = false','supports_websockets = false',''].join('\n'));
 fs.writeFileSync(path.join(cwd,'AGENTS.md'),instruction+'\n');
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

function git(e,...args){const r=spawnSync('git',args,{...e,encoding:'utf8',timeout:10000});if(r.status!==0)throw Error('git '+args[0]+' failed '+safe(r.stderr||r.error?.message));return r.stdout.trim();}
function testExit(e){const r=spawnSync(process.execPath,['qa.mjs'],{...e,encoding:'utf8',timeout:10000});return {exit:r.status,expectedFail:r.stdout.includes('BUG_OBSERVED_421'),expectedPass:r.stdout.includes('BUG_FIXED_741')};}
function provision(e){
 const files={'title.txt':'First title\n','summary.txt':'First summary\n','arithmetic.mjs':'export function add(a,b){return a-b;}\n','qa.mjs':"import {add} from './arithmetic.mjs';\nif(add(6,3)!==9 || add(4,-1)!==3){console.log('BUG_OBSERVED_421');process.exitCode=1;}else{console.log('BUG_FIXED_741');}\n"};
 for(const [n,s] of Object.entries(files))fs.writeFileSync(path.join(e.cwd,n),s);
 git(e,'init','-q');git(e,'config','core.autocrlf','false');git(e,'add','--','AGENTS.md',...Object.keys(files));git(e,'-c','user.name=Offline Fixture','-c','user.email=pocketcode@localhost','commit','-q','-m','Initial fixed inputs');git(e,'update-ref','refs/pocketcode/checkpoints/fixed','HEAD');
 return testExit(e);
}
function changed(e){const read=n=>fs.readFileSync(path.join(e.cwd,n),'utf8').trim();return read('title.txt')==='Second title'&&read('summary.txt')==='Second summary';}
function revert(e){
 const ref='refs/pocketcode/checkpoints/fixed';const checkpoint=git(e,'rev-parse',ref),tip=git(e,'rev-parse','HEAD');
 const paths=git(e,'diff','--name-only').split('\n').filter(Boolean).sort();
 if(!e.cwd.startsWith(tmp+path.sep)||path.resolve(git(e,'rev-parse','--show-toplevel'))!==path.resolve(e.cwd)||checkpoint!==tip||git(e,'diff','--cached','--name-only')||git(e,'ls-files','--others','--exclude-standard')||paths.some(p=>!['arithmetic.mjs','title.txt','summary.txt'].includes(p)))throw Error('dirty, extra paths, changed HEAD or unrelated repository');
 git(e,'restore','--source='+ref,'--worktree','--no-recurse-submodules','--','title.txt','summary.txt','arithmetic.mjs');
 return {changedPaths:paths,clean:!git(e,'status','--porcelain'),sameHead:git(e,'rev-parse','HEAD')===tip,originalFailure:testExit(e).expectedFail};
}
async function cliTest(label,id){
 active=label;const args=id?['exec','resume','--json','--skip-git-repo-check','--model',model,'--effort','high',id,'-']:['exec','--json','--skip-git-repo-check','--model',model,'--effort','high','--sandbox','workspace-write','-'];
 const row={label,args:args.map(s=>s===id?'<thread-id>':s),events:[],sameThread:false};report.exec.push(row);let tid='';
 const p=begin(args,cliEnv,row,m=>{
  const name=String(m.type||'');const i=m.item||{};
  if(name==='thread.started'){tid=m.thread_id||m.threadId||'';row.sameThread=id?tid===id:!!tid;}
  if(name==='item.completed'&&i.type==='agent_message')row.reply=i.text===expected(label);
  if(name==='error'||name==='turn.failed')row.error=safe(m.message||m.error?.message||name);
  if(row.events.length<50)row.events.push([name,i.type||null,i.status||i.severity||null,i.exit_code??null]);
 });
 const timer=setTimeout(()=>{row.timeout=true;p.child.kill();},35000);p.child.stdin.end(ask(label));await p.done;clearTimeout(timer);row.protocolPass=!!(row.exitCode===0&&row.reply&&row.sameThread&&row.events.some(e=>e[0]==='turn.completed'));save();return tid;
}
async function appTest(label,id){
 active=label;const args=['app-server','--stdio'];const row={label,events:[],requests:[],snapshotTurns:0,deltaCount:0};report.appServer.push(row);let tid='',next=0,deltas='',done=false,callbacks=new Map();
 const preview=new Map();
 const observedChild={threads:new Set(),completed:0};
 const p=begin(args,appEnv,row,m=>{
   if(m.id!=null&&!m.method){const cb=callbacks.get(m.id);if(cb){callbacks.delete(m.id);cb(m);}return;}
   if(m.id!=null){
     const info=m.params||{};const command=String(info.command||'').replaceAll('\\\\','\\');
     const normalized=command.split(String.fromCharCode(92,92)).join(String.fromCharCode(92));
     const double=String.fromCharCode(34), single=String.fromCharCode(39);const acceptableCmd=process.platform==='win32'?['pwsh.exe','powershell.exe'].flatMap(n=>(process.env.PATH||'').split(';').filter(Boolean).map(d=>double+path.join(d,n)+double+' -NoProfile -Command '+double+'& '+single+process.execPath+single+' qa.mjs'+double)):[];
     const knownCommand=acceptableCmd.some(cmd=>cmd.toLowerCase()===normalized.toLowerCase());
     const fixed=label==='app_repair' && info.cwd===appEnv.cwd && knownCommand && tid===info.threadId;
     const change=preview.get(info.itemId)||[];
     const expectedPaths=label==='app_patch'?['summary.txt','title.txt']:label==='app_repair'?['arithmetic.mjs']:[];
     const actualPaths=change.map(s=>path.relative(appEnv.cwd,path.resolve(appEnv.cwd,s.path))).sort();
     const validPatch=expectedPaths.length>0&&JSON.stringify(expectedPaths)===JSON.stringify(actualPaths)&&!info.grantRoot&&info.threadId===tid&&change.every(c=>{const edits=String(c.diff).split('\n').filter(s=>s.startsWith('+')||s.startsWith('-')).join('\n'); const allow={'title.txt':'-First title\n+Second title','summary.txt':'-First summary\n+Second summary','arithmetic.mjs':'-export function add(a,b){return a-b;}\n+export function add(a,b){return a+b;}'};return c.kind?.type==='update'&&!c.kind?.move_path&&!c.kind?.movePath&&allow[path.basename(c.path)]===edits;});
     row.requests.push({method:m.method,matchingCwd:info.cwd===appEnv.cwd,knownCommand,validPatch,previewCount:actualPaths.length,kind:info.kind||'',fields:rootNames(info)});
     if(m.method==='item/commandExecution/requestApproval')write({id:m.id,result:{decision:fixed?'accept':'decline'}});
     else if(m.method==='item/fileChange/requestApproval')write({id:m.id,result:{decision:validPatch?'accept':'decline'}});
     else write({id:m.id,error:{code:-32601,message:'Unsupported request'}});return;
   }
   if(!m.method)return;
   if(label==='agent_isolation'){
     if(m.method==='thread/started'&&m.params?.thread?.parentThreadId)observedChild.threads.add(m.params.thread.id);
     if(tid&&m.params?.threadId&&m.params.threadId!==tid){observedChild.threads.add(m.params.threadId);if(m.method==='turn/completed'&&m.params.turn?.status==='completed')observedChild.completed++;return;}
   }
   if(m.method==='item/started' && m.params?.item?.type==='fileChange')preview.set(m.params.item.id,m.params.item.changes||[]);
   if(m.method==='item/started'&&m.params?.item?.type==='fileChange')row.changeDetails=m.params.item.changes.map(c=>({keys:rootNames(c),kind:c.kind,base:path.basename(c.path),diffBytes:c.diff?.length}));
   if(m.method==='item/fileChange/patchUpdated')preview.set(m.params.itemId,m.params.changes||[]);
   const i=m.params?.item||{};
   if(m.method==='item/agentMessage/delta'){row.deltaCount++;deltas+=m.params.delta||'';return;}
   if(m.method==='item/completed'&&i.type==='agentMessage')row.reply=i.text===(label==='long_answer'||label==='auto_long'?longText:expected(label));
   if(m.method==='turn/completed'){row.status=m.params.turn?.status;done=true;}
   if(m.method==='thread/compacted'||(m.method==='item/completed'&&i.type==='contextCompaction'))row.compactionEvent=true;
   if(m.method==='turn/diff/updated')row.diffReceived=Boolean(m.params.diff);
   if(m.method==='error')row.error=safe(m.params?.error?.message||'error');
   if((m.method==='turn/completed'||m.method==='item/completed'||m.method==='turn/started'||m.method==='thread/compacted')&&row.events.length<60)row.events.push([m.method,i.type||null,i.status||null,i.exitCode??null]);
 });
 const write=m=>p.child.stdin.write(JSON.stringify(m)+'\n');
 function rpc(method,params){const rid=++next;return new Promise((resolve,reject)=>{const timer=setTimeout(()=>{callbacks.delete(rid);reject(Error(method+' timeout'));},13000);callbacks.set(rid,m=>{clearTimeout(timer);if(m.error)reject(Error(method+' '+safe(m.error.message)));else resolve(m.result);});write({id:rid,method,params});});}
 try {
  await rpc('initialize',{clientInfo:{name:'pocketcode_desktop_fixture',title:'PocketCode offline test',version:'1.0.0'},capabilities:{experimentalApi:true,requiredHumanApproval:true,explicitGatewayOauth:true}});write({method:'initialized'});
  const attach={cwd:appEnv.cwd,approvalPolicy:'on-request',approvalsReviewer:'user',sandbox:'workspace-write',model,modelProvider:provider};
  if(label.startsWith('auto_'))attach.config={model_auto_compact_token_limit:autoThreshold};
  const t=id?await rpc('thread/resume',{...attach,threadId:id}):await rpc('thread/start',{...attach,ephemeral:false});
  tid=t.thread.id;row.threadMatched=id?tid===id:!!tid;row.snapshotTurns=t.thread.turns?.length??0;
  if(label==='compact')await rpc('thread/compact/start',{threadId:tid});
  else await rpc('turn/start',{threadId:tid,input:[{type:'text',text:label==='agent_isolation'?'PARENT_PRIVATE_ONLY_921. Test an isolated child thread.':label==='isolation_first'?'FRESH_THREAD_PRIVATE_VALUE_739':ask(label),text_elements:[]}],effort:'high'});
  for(let n=0;n<500&&!done&&p.child.exitCode===null;n++)await delay(60);
  if(label==='agent_isolation'){for(let i=0;i<100&&observedChild.completed===0;i++)await delay(40);row.observedChildThreads=observedChild.threads.size;row.completedChildTurns=observedChild.completed;}
  if(label==='compact'&&!done)row.timeout=true;
  if(label!=='compact')row.deltaMatch=deltas===(label==='long_answer'||label==='auto_long'?longText:expected(label));
  const snapshot=await rpc('thread/read',{threadId:tid,includeTurns:true});row.readTurns=snapshot.thread?.turns?.length??0;
  row.passed=!!(row.threadMatched&&row.status==='completed'&&(label==='compact'?row.compactionEvent:row.reply&&row.deltaMatch));
 }catch(e){row.error=safe(e.message);row.passed=false;}
 finally{p.child.stdin.end();const kill=setTimeout(()=>p.child.kill(),2500);await p.done;clearTimeout(kill);save();}
 return tid;
}
try{
 const c=report.checks;
 report.strictNegativeControl={};
 const neg=envFor('negative');const confFile=path.join(neg.env.CODEX_HOME,'config.toml');
 fs.writeFileSync(confFile,fs.readFileSync(confFile,'utf8').replace('approval_policy = "never"','approval_policy = "untrusted"'));
 const invalid=spawnSync(exe,['app-server','--strict-config','--print-startup-config'],{...neg,encoding:'utf8',timeout:12000});
 report.strictNegativeControl={approvalPolicy:'untrusted',exitCode:invalid.status,rejected:invalid.status!==0};
 for(const [name,e,probe] of [['exec',cliEnv,cliTest],['app',appEnv,appTest]]){
  const initial=provision(e);const tid=await probe(name+'_patch');const cross=changed(e);const restored=tid?await probe(name+'_repair',tid):null;const after=testExit(e);
  const events=capture.filter(r=>r.label.startsWith(name+'_'));const outcomes=events.filter(r=>r.label.endsWith('_repair'));
  c[name]={initial,repoInstruction:events.some(r=>r.repoInstruction),crossFilePatch:cross,originalSessionRestored:!!tid&&tid===restored&&outcomes.some(r=>r.hadPriorReply),preFixFailureReachedEngine:outcomes.some(r=>r.toolSawFailure),postFixPassReachedEngine:outcomes.some(r=>r.toolSawPass),after,rollback:revert(e),patchRoute:events.filter(x=>x.toolScheduled).map(x=>x.toolScheduled),failureCategories:[...new Set(events.map(x=>x.fixtureFailure).filter(Boolean))]};
 }
 const long=await appTest('long_answer');if(long)await appTest('compact',long);
 const a=await appTest('isolation_first');const b=await appTest('isolation_second');
 await appTest('agent_isolation');
 const agentRows=capture.filter(r=>r.label==='agent_isolation');
 c.subagentIsolation={parentCanaryObserved:agentRows[0]?.parentContext===true,spawnSent:agentRows[0]?.toolScheduled==='spawn_agent',childRequests:agentRows.filter(r=>r.child).length,childWithoutParentCanary:agentRows.some(r=>r.child)&&agentRows.filter(r=>r.child).every(r=>!r.parentContext)};
 const auto=await appTest('auto_long');if(auto)await appTest('auto_next',auto);
 const autoRows=report.appServer.filter(t=>t.label.startsWith('auto_'));c.automaticCompaction={threshold:autoThreshold,syntheticReportedUsage:19007,observed:!!autoRows.find(t=>t.compactionEvent),sentLongContext:capture.some(r=>r.label.startsWith('auto_')&&r.longLog),postCompactContextShortened:capture.some(r=>r.label==='auto_next'&&r.index>1&&!r.longLog)};
 c.manualCompact=report.appServer.some(r=>r.label==='compact'&&r.passed)&&capture.some(r=>r.label==='compact'&&r.longLog);
 c.distinctThreadIsolation=!!a&&!!b&&a!==b&&capture.some(r=>r.label==='isolation_first'&&r.isolationSecret)&&capture.some(r=>r.label==='isolation_second'&&!r.isolationSecret);
 report.notMeasured=['Model decision quality','Restricted service acceptance','Android ARM64 execution','Device background survival'];
 report.tools=toolList;
 const integration=r=>r.initial.exit===1&&r.initial.expectedFail&&r.repoInstruction&&r.crossFilePatch&&r.originalSessionRestored&&r.preFixFailureReachedEngine&&r.postFixPassReachedEngine&&r.after.exit===0&&r.after.expectedPass&&r.rollback.changedPaths.length===3&&r.rollback.clean&&r.rollback.sameHead&&r.rollback.originalFailure;
 report.results={execTransport:report.exec.length===2 && report.exec.every(r=>r.protocolPass),execPatchAndTests:integration(c.exec),appTransport:report.appServer.filter(r=>r.label.startsWith('app_')).every(r=>r.passed),appPatchAndTests:integration(c.app),appDiff:report.appServer.some(r=>r.label==='app_patch'&&r.diffReceived),appManualCompact:c.manualCompact,appAutomaticCompact:c.automaticCompaction.observed&&c.automaticCompaction.sentLongContext&&c.automaticCompaction.postCompactContextShortened,appSubagentIsolation:report.appServer.some(t=>t.label==='agent_isolation'&&t.completedChildTurns>0&&t.observedChildThreads>0)&&c.subagentIsolation.parentCanaryObserved&&c.subagentIsolation.spawnSent&&c.subagentIsolation.childWithoutParentCanary,appDistinctThreadIsolation:c.distinctThreadIsolation};
 report.integrationOutcome={interactiveRoute:report.strictConfig&&report.appServer.every(s=>s.passed&&s.exitCode===0)&&Object.entries(report.results).filter(([k])=>k.startsWith('app')).every(([,v])=>v),noninteractiveRoute:report.strictConfig&&report.results.execTransport&&report.results.execPatchAndTests};
 report.passed=report.integrationOutcome.interactiveRoute&&report.integrationOutcome.noninteractiveRoute;
}catch(e){report.runnerError=safe(e.message);report.passed=false;}
finally{for(const c of tracked)c.kill();srv.closeAllConnections();srv.close();save();console.log(JSON.stringify(report,null,2));process.exitCode=report.passed?0:1;}

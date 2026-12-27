import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { readFile, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { randomUUID } from "node:crypto";


const [dir, label, pid, round] = process.argv.slice(2);
assert.equal(process.env.ST_DB_PORT, "13310");
assert.equal(process.env.SERVER_PORT, "18085");
assert.match(label, /^\d+-(platform|virtual)-(4|12)-(224|448)$/);
assert.match(pid, /^\d+$/);
const base = "http://127.0.0.1:18085";
const password = "Sprint2026!";
const command = (name, ...args) => execFileSync(
  join(process.env.JAVA_HOME, "bin", name + (process.platform === "win32" ? ".exe" : "")),
  args, {encoding: "utf8", timeout: 30000, maxBuffer: 8 << 20}
);
async function call(path, headers, body, conflict = false) {
  const start = performance.now();
  const r = await fetch(base + "/api/v1/" + path, {
    headers: {...headers, "Content-Type":"application/json", "X-Sport":"1", "Idempotency-Key":randomUUID()},
    method:body ? "POST" : "GET", body:body && JSON.stringify(body),
    signal: AbortSignal.timeout(12000), redirect:"error"
  });
  const data = await r.json();
  if (r.status !== 200 && !(conflict && r.status === 409)) throw Error(path + " HTTP " + r.status);
  return {data, status:r.status, ms:+(performance.now()-start).toFixed(3), cookie:r.headers.get("set-cookie")?.split(";")[0]};
}
async function setup() {
  const admin = {Cookie:(await call("login", {}, {login:"admin",role:"ADMIN",password})).cookie};
  const product = (await call("commands/product",admin,{
    name:"JVM",sport:"体能",price:150,duration:60,kind:"SINGLE",hold_minutes:30,cancel_hours:1
  })).data.id;
  const families = [];
  for(let i=0;i<12;i++){
    const login="jvm"+randomUUID().slice(0,8);
    await call("register",{}, {login,name:login,password,inviter:"3"});
    const auth={Authorization:"Bearer "+(await call("login",{}, {login,password,role:"STUDENT"})).data.token};
    const child=(await call("commands/child",auth,{name:login,age:12,goal:"跳远"})).data.id;
    families.push({auth,child});
  }
  return {admin, families, product};
}
// The controller pipes temporary sessions between processes. Never persist them to the report.
let input="";
for await(const chunk of process.stdin) input+=chunk;
const session=input.trim()?JSON.parse(input):await setup();
const {admin,families,product}=session;
const key=(await readFile(new URL("../.secrets/local/sport.metrics.token",import.meta.url),"utf8")).trim();
async function metrics(){
  const r=await fetch(base+"/actuator/prometheus",{headers:{Authorization:"Bearer "+key},redirect:"error",signal:AbortSignal.timeout(8000)});
  assert.equal(r.status,200);
  const result={};
  for(const line of (await r.text()).split("\n")){
    const m=line.match(/^(hikaricp_connections_(?:acquire_seconds_(?:sum|count)|timeout_total|max)|process_cpu_time_ns_total|jvm_gc_pause_seconds_(?:sum|count))(?:\{.*\})? ([\d.eE+-]+)/);
    if(m)result[m[1]]=(result[m[1]]??0)+Number(m[2]);
  }
  assert.equal(result.hikaricp_connections_max, Number(label.split("-")[2]));
  return result;
}
async function reads(n) {
  const samples=[];
  let next=0;
  await Promise.all(Array.from({length:96},async()=>{
    while(next<n){
      const {auth}=families[next++%families.length];
      const r=await call("workspace?section=SESSION",auth);
      assert.equal(r.data.me.role,"STUDENT");
      samples.push(r.ms);
    }
  }));
  return samples;
}
const slots=[];
for(let i=0;i<5;i++){
  const starts=new Date(Date.now()+(250+Number(round)*6+i)*86400000).toISOString().slice(0,10)+"T12:00";
  slots.push((await call("commands/schedule",admin,{product,coach:"3",venue:"1",starts,capacity:1,step:1})).data.id);
}
const jcmd=(...args)=>command("jcmd",pid,...args);
const recording=join(dir,label+".jfr");
jcmd("JFR.start","name=lab","settings=profile","jdk.VirtualThreadStart#enabled=true","maxsize=32m");
await reads(192);
// Keep a fixed, closed-loop population, with no automatic retry during a measurement.
const before=await metrics(), t=performance.now();
const read=await reads(960), elapsed=performance.now()-t, after=await metrics();
const races=[];
for(const slot of slots){
  const result=await Promise.all(families.map(async({auth,child})=>{
    const {status,ms}=await call("commands/order",auth,{product,slot,expected:150,child},true);
    return {status,ms};
  }));
  assert.equal(result.filter(r=>r.status===200).length,1);
  races.push(result);
}
jcmd("JFR.stop","name=lab","filename="+recording);
const summary=command("jfr","summary",recording);
const events={};
for(const line of summary.split("\n")){
  const m=line.match(/^\s+jdk\.(VirtualThreadStart|VirtualThreadPinned|JavaMonitorEnter|ThreadPark|GarbageCollection|ObjectAllocationSample|ExecutionSample)\s+(\d+)/);
  if(m)events[m[1]]=Number(m[2]);
}
assert.equal(events.VirtualThreadStart>0,label.includes("virtual"));
const samples=command("jfr","print","--json","--events","jdk.VirtualThreadPinned","--stack-depth","5",recording);
const pins={};
for (const e of JSON.parse(samples).recording.events){
  const names=e.values.stackTrace?.frames.map(f=>f.method.type.name+"."+f.method.name)??[];
  const top=names.find(n=>!n.startsWith("java/lang/VirtualThread"))??"unknown";
  pins[top]=(pins[top]??0)+1;
}
await writeFile(join(dir,label+".json"),JSON.stringify({label,elapsed,read,before,after,slots,races,events,pins})+"\n");
process.stdout.write(JSON.stringify(session));

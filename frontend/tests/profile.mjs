// Fixed to an ephemeral local database. Never collect SQL literals, bind values or account details.
import { spawn } from "node:child_process";
import { once } from "node:events";
import { appendFileSync, writeFileSync, readFileSync } from "node:fs";
import { createHash } from "node:crypto";
import { fileURLToPath } from "node:url";
import { monitorEventLoopDelay } from "node:perf_hooks";
import assert from "node:assert/strict";
let dir, mysql, poll, dbError, close, start, prevProbe, sqlSeq=0;
const lag=monitorEventLoopDelay({resolution:20});
const url=name=>new URL(name,dir);
const n = v=> Math.round(v*1000)/1000;
const query=`
select 'db',unix_timestamp(now(3)),variable_name,variable_value
from performance_schema.global_status where variable_name in
('Innodb_row_lock_waits','Innodb_row_lock_time','Innodb_buffer_pool_reads','Innodb_buffer_pool_read_requests',
'Innodb_log_waits','Innodb_data_fsyncs','Threads_running','Innodb_deadlocks','Innodb_os_log_written','Slow_queries');
select 'sql',unix_timestamp(now(3)),digest,count_star,round(sum_timer_wait/1e9,3),sum_rows_examined,sum_rows_sent,
round(sum_lock_time/1e9,3),sum_no_index_used,round(max_timer_wait/1e9,3),sum_created_tmp_disk_tables
from performance_schema.events_statements_summary_by_digest
where schema_name='sporttutor' and digest is not null and count_star>10
and digest_text not like '%performance_schema%' and digest_text not like '%flyway_schema_history%';
`;
const labels=`
select 'key',digest,replace(replace(replace(digest_text,char(10),' '),char(9),' '),char(13),' ')
from performance_schema.events_statements_summary_by_digest
where schema_name='sporttutor' and digest is not null and count_star>10
and digest_text not like '%performance_schema%' and digest_text not like '%flyway_schema_history%';
`;
function snap(){
 if(!dbError && mysql.stdin.writable)mysql.stdin.write((sqlSeq===6?labels:"")+query+"select 'end',"+(++sqlSeq)+",unix_timestamp(now(3));\n");
}
export async function init(name){
 const project=process.env.ST_LAB_PROJECT;
 assert.match(project,/^sporttutor-lab-[0-9a-f]{32}$/);
 assert.match(name,/^(baseline|tuned)$/);
 dir=new URL("../../验证记录/"+name+"/",import.meta.url);
 writeFileSync(url("db.tsv"),"");
 writeFileSync(url("probes.jsonl"),"");
 const compose=fileURLToPath(new URL("../../deploy/compose.yaml",import.meta.url));
 mysql=spawn("docker",["compose","-p",project,"-f",compose,"exec","-T","mysql","sh","-c",
   "MYSQL_PWD=$(cat /run/secrets/db_root) mysql -uroot --unbuffered -NB sporttutor"],{windowsHide:true});
 mysql.stdin.on("error",e=>{dbError=e});
 mysql.stderr.on("data",buf=>{console.error(buf.toString().slice(0,300))});
 mysql.stdout.on("data",buf=>appendFileSync(url("db.tsv"),buf));
 close=once(mysql,"close");
 mysql.stdin.write("select 'connected',unix_timestamp(now(3));\n");
 await Promise.race([once(mysql.stdout,"data"),close.then(()=>{throw Error("No database probe")})]);
 lag.enable();
}
export function begin(ms){
 start=ms;
 snap();
 poll=setInterval(snap,10000);
 return createHash("sha256").update(readFileSync(new URL("load.mjs",import.meta.url))).update(readFileSync(new URL("profile.mjs",import.meta.url))).digest("hex");
}
export function sample(text){
 const t=Date.now();
 const point={ms:t,deltaMs:prevProbe?t-prevProbe:0,lagMaxMs:n(lag.max/1e6),lagP99Ms:n(lag.percentile(99)/1e6)};
 prevProbe=t;
 lag.reset();
 for(const line of text.split("\n")){
   if(line.startsWith("sport_signal_value{")){
     const metric=line.match(/metric="([a-z_]+)"/)?.[1];
     if(metric)point[metric]=Number(line.slice(line.lastIndexOf(" ")+1));
   }
   if(!/^(hikaricp_connections_|jvm_gc_pause_seconds_|jvm_gc_memory_allocated_bytes_total|jvm_memory_used_bytes|process_cpu_usage|system_cpu_usage|tomcat_threads_busy_threads|process_cpu_time_seconds_total)/.test(line)) continue;
   const key=line.split(/[{ ]/,1)[0], value=Number(line.slice(line.lastIndexOf(" ")+1));
   if(!Number.isFinite(value)) continue;
   if(key==="jvm_memory_used_bytes"&&!line.includes('area="heap"'))continue;
   if(key.endsWith("_bucket")) continue;
   point[key]=key.endsWith("_max")?Math.max(point[key]||0,value):(point[key]||0)+value;
 }
 appendFileSync(url("probes.jsonl"),JSON.stringify(point)+"\n");
}
export async function finish(rows){
 clearInterval(poll);
 snap();
 mysql.stdin.end(labels);
 const [exit]=await close;
 lag.disable();
 if(exit||dbError)throw Error("MySQL probe failed");
 const bySecond=new Map();
 for(const r of rows){
   if(!bySecond.has(r.second))bySecond.set(r.second,[]);
   bySecond.get(r.second).push(r.ms);
 }
 const timeline=[...bySecond.entries()].map(([s,lat])=>{
   lat.sort((a,b)=>a-b);
   return [s,lat.length,...[.5,.95,.99,1].map(q=>n(lat[Math.ceil(lat.length*q)-1]))].join(",");
 });
 writeFileSync(url("seconds.csv"),"second,count,p50,p95,p99,max\n"+timeline.join("\n")+"\n");
}

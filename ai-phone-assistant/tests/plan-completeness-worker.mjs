import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
const file = process.argv[2] ?? new URL('../deepseek-proxy/worker.js', import.meta.url);
const source = await readFile(file);
const {default: worker} = await import('data:text/javascript;base64,' + source.toString('base64'));
const env = {ASSISTANT_ACCESS_TOKEN:'fixture', DEEPSEEK_API_KEY:'mock'};
let queue = [], sent = [];
globalThis.fetch = async (_url, request) => {
 sent.push(JSON.parse(request.body));
 return Response.json({choices:[{finish_reason:'stop',message:{content:JSON.stringify(queue.shift())}}]});
};
const text = 'Открой Озон, нажми поиск и введи белый моющий пылесос до двадцати тысяч';
const value = 'белый моющий пылесос до двадцати тысяч';
const input = {protocol:2,command:text,plan_diagnostics:true,required_plan:'search_or_fill',
 command_sequences:true,draft_sequences:true,history:[],apps:[{id:0,name:'Ozon'}],current:null};
const call = async body => {
 const response = await worker.fetch(new Request('https://fixture.test/command',{
  method:'POST',headers:{authorization:'Bearer fixture'},body:JSON.stringify(body)
 }),env);
 return {status:response.status, data:await response.json()};
};
const open = {action:'open_app',app_id:0};
const full = {action:'sequence',app_id:0,steps:[
 {action:'open_app'}, {action:'click',target:'Поиск'}, {action:'fill',target:'Поиск',value}
]};
queue.push(open,full);
let answer = await call(input);
assert.equal(answer.data.action,'sequence');
assert.equal(answer.data.steps.at(-1).value,value);
assert.equal(sent.length,2);
assert.deepEqual(sent.map(x=>JSON.parse(x.messages.at(-1).content).command),[text,text]);
assert.match(sent[1].messages[0].content,/omitted operations/);
queue.push(open,open);
answer=await call(input);
assert.equal(answer.data.action,'reply');
assert.equal(answer.data.diagnostic,'plan_incomplete');
queue.push(open);
answer=await call({...input,required_plan:undefined,plan_diagnostics:false});
assert.equal(answer.data.action,'open_app');
assert.equal(answer.data.diagnostic,undefined);
const invalid = {action:'sequence',app_id:0,steps:[{action:'open_app'},{action:'purchase'},{action:'fill',target:'Поиск',value}]};
queue.push(invalid,invalid);
assert.equal((await call(input)).data.diagnostic,'plan_incomplete');
assert.equal((await call({...input,command:'x'.repeat(501)})).data.code,'invalid_command');
assert.equal((await call({...input,history:[{role:'system',content:'x'}]})).data.code,'invalid_history');
assert.equal((await call({...input,alternatives:['a','b','c']})).data.code,'invalid_alternatives');
assert.equal((await call({...input,apps:[{id:0,name:'A'},{id:0,name:'B'}]})).data.code,'invalid_apps');
console.log('0.9.17 Worker completeness: exact text, one retry, bounded refusal diagnostics and compatible old client');

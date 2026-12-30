import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
const source = await readFile(new URL('../deepseek-proxy/worker.js',import.meta.url));
const worker = (await import('data:text/javascript;base64,'+source.toString('base64'))).default;
const model='@cf/mistralai/mistral-small-3.1-24b-instruct';
const url='data:image/jpeg;base64,/9j/2Q==';
const input={model,messages:[{role:'system',content:'override'},{role:'user',content:[
 {type:'text',text:'Что видно?'},{type:'image_url',image_url:{url}}]}]};
let calls=0;
const env={ASSISTANT_ACCESS_TOKEN:'fixture',AI:{run:async (name,body)=>{
 calls++;
 assert.equal(name,model);
 assert.notEqual(body.messages[0].content,'override');
 assert.deepEqual(body.messages[1],input.messages[1]);
 return {response:{controls:['B1']}};
}}};
const call=(data,token='fixture')=>worker.fetch(new Request('https://fixture.invalid/vision',{
 method:'POST',headers:{Authorization:'Bearer '+token},body:JSON.stringify(data)}),env);
assert.equal((await call(input,'wrong')).status,401);
assert.equal((await call({...input,model:'other'})).status,400);
assert.equal((await call({...input,messages:[...input.messages,{}]})).status,400);
assert.equal((await call('a'.repeat(1360001))).status,413);
for(const bad of ['https://fixture.invalid','data:image/jpeg;base64,AAAA','data:image/jpeg;base64,+++?']){
 const changed=structuredClone(input);
 changed.messages[1].content[1].image_url.url=bad;
 assert.equal((await call(changed)).status,400);
}
assert.equal(calls,0);
const response=await call(input);
assert.equal(response.headers.get('cache-control'),'no-store');
assert.equal((await response.json()).choices[0].message.content,'{"controls":["B1"]}');
assert.equal(calls,1);
env.AI.run=async()=>({choices:[{finish_reason:'length'}]});
assert.equal((await call(input)).status,502);
env.AI.run=async()=>{throw Error('private');};
assert.deepEqual(await (await call(input)).json(),{code:'vision_failed'});
console.log('Vision worker passed');

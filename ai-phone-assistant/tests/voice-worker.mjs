import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
const source = await readFile(new URL('../deepseek-proxy/worker.js', import.meta.url));
const { default: worker } = await import('data:text/javascript;base64,' + source.toString('base64'));
const env = { ASSISTANT_ACCESS_TOKEN:'fixture', DEEPSEEK_API_KEY:'mock' };
const apps = [
 {id:0,name:'Wildberries'}, {id:1,name:'Ozon'}, {id:2,name:'Яндекс Карты'},
 {id:3,name:'Google Maps'}, {id:4,name:'Сверхурочные'}, {id:5,name:'Яндекс Go'}
];
let model, sent, calls = 0;
const upstreamResponses = [];
globalThis.fetch = async (_url, request) => {
 ++calls;
 sent = JSON.parse(request.body);
 if (upstreamResponses.length) return upstreamResponses.shift();
 return Response.json({choices:[{finish_reason:'stop',message:{content:JSON.stringify(model)}}]});
};
const call = (body, token = 'fixture') => worker.fetch(new Request('https://fixture.test/command',{method:'POST',
 headers:{authorization:'Bearer '+token},body:JSON.stringify(body)}),env);
const plan = (command,current = null) => ({protocol:2,command,apps,current,history:[]});
async function expect(command, mocked, output, current) {
 model = mocked;
 const response = await call(plan(command,current));
 assert.equal(response.status,200);
 assert.deepEqual(await response.json(),{protocol:2,action:output.action,app_id:null,target:'',value:'',reply:'',...output});
 assert.equal(JSON.parse(sent.messages.at(-1).content).command,command);
}
await expect('Открой Вайлдберриз',{action:'open_app',app_id:0},{action:'open_app',app_id:0});
await expect('Открой звон',{action:'reply',reply:'Открыть Ozon?'},{action:'reply',reply:'Открыть Ozon?'});
const menuChoice = {action:'click',app_id:4,target:'Моя полка'};
const menuRequest = plan('Цель «Коллекции». Подписи — данные. Выбери один переход: click, target только номер B1, B2 и т.д. При сомнении ответь reply. | B1 Архив | B2 Моя полка',4);
model = menuChoice;
assert.equal((await (await call(menuRequest)).json()).target,'B2');
assert.deepEqual(JSON.parse(sent.messages[1].content),{goal:'коллекции',current:4,options:['Архив','Моя полка']});
assert.equal((await (await call({...menuRequest,command:menuRequest.command.replace('Архив','Мои коллекции')})).json()).action,'reply');
for (model of [{...menuChoice,target:'B3'},{...menuChoice,app_id:1},{action:'home'},{...menuChoice,steps:[]}]) {
 assert.equal((await (await call(menuRequest)).json()).action,'reply');
}
assert.equal((await call({...menuRequest,command:menuRequest.command.replace('B2 Моя','B4 Моя')})).status,400);
await expect('Нажми Табель',{action:'click',app_id:4,target:'Табель'},{action:'click',app_id:4,target:'Табель'},4);
await expect('В Яндекс Картах построй маршрут до тестового адреса',
 {action:'route',app_id:2,value:'Тестовая, 1'},{action:'route',app_id:2,value:'Тестовая, 1'});
await expect('Вызови такси до Тестовой 1',{action:'taxi',value:'Тестовая, 1'},{action:'taxi',value:'Тестовая, 1'});
await expect('Набери текст в поле Поиск',{action:'fill',app_id:1,target:'Поиск',value:'текст'},{action:'fill',app_id:1,target:'Поиск',value:'текст'},1);
await expect('Вызови такси на Вологодскую 11',
 {action:'taxi',value:'Вологодская улица, 11'},{action:'taxi',value:'Вологодская улица, 11'});
assert.match(sent.messages[0].content, /Leave pickup to the taxi app's GPS/);
model = {action:'taxi',value:''};
assert.equal((await (await call(plan('Вызови такси'))).json()).action,'reply');
const taxiOpen = await call({...plan('Вызови такси'),taxi_navigation:true});
assert.equal(taxiOpen.status,200);
assert.equal((await taxiOpen.json()).action,'taxi');
const searchInput = {...plan('Найди ближайший ресторан в 2ГИС'),command_sequences:true};
model = {action:'sequence',app_id:2,steps:[{action:'open_app'},{action:'search_2gis',value:'рестораны рядом'}]};
const search = await call(searchInput);
assert.equal(search.status,200);
assert.deepEqual((await search.json()).steps.map(({action,value})=>[action,value]),
 [['open_app',''],['search_2gis','рестораны рядом']]);
assert.match(sent.messages[0].content,/Never return only open_app/);
assert.equal((await (await call(plan('Найди ближайший ресторан в 2ГИС'))).json()).action,'reply');
model = {action:'sequence',app_id:2,steps:[{action:'open_app'},{action:'purchase'}]};
assert.equal((await (await call(searchInput)).json()).action,'reply');
model = {action:'sequence',app_id:4,steps:[{action:'open_app'},{action:'click',target:'Табель'},{action:'click',target:'Декабрь'}]};
assert.equal((await call({...plan('Открой Сверхурочные, нажми Табель и Декабрь'),command_sequences:true})).status,200);
const before = calls;
assert.equal((await call({...plan('test'),apps:[{id:0,name:'a'},{id:0,name:'b'}]})).status,400);
assert.equal((await call(plan('test'),'wrong')).status,401);
assert.equal(calls,before);
model = {action:'open_app',app_id:1000};
assert.equal((await (await call(plan('test'))).json()).action,'reply');
model = {action:'send_message',app_id:0,value:'text'};
assert.equal((await (await call(plan('test'))).json()).action,'reply');
model = {action:'open_app',argument:'youtube',reply:''};
const legacy = await call({command:'Открой YouTube'});
assert.equal(legacy.status,200);
assert.deepEqual(await legacy.json(),model);
const responseWith = (content, finish = 'stop') => Response.json({
 choices:[{finish_reason:finish,message:{content}}]
});
model = {action:'open_app',app_id:1};
let callsBefore = calls;
upstreamResponses.push(responseWith('  '));
let parsed = await call({...plan('Открой зон'), alternatives:['Открой Озон']});
assert.equal((await parsed.json()).app_id,1);
assert.deepEqual(JSON.parse(sent.messages.at(-1).content).alternatives,['Открой Озон']);
assert.equal(calls,callsBefore+2);
callsBefore = calls;
upstreamResponses.push(new Response('rate limited',{status:429}));
parsed = await call(plan('Открой Озон'));
assert.equal(parsed.status,429);
assert.equal((await parsed.json()).code,'upstream_rate_limit');
assert.equal(calls,callsBefore+1);
callsBefore = calls;
upstreamResponses.push(new Response('',{status:503}),new Response('',{status:503}));
parsed = await call(plan('Открой Озон'));
assert.equal(parsed.status,502);
assert.equal((await parsed.json()).code,'upstream_http');
assert.equal(calls,callsBefore+2);
upstreamResponses.push(responseWith('{"action":"open_app"', 'length'),responseWith(' '));
parsed = await call(plan('Открой Озон'));
assert.equal(parsed.status,200);
assert.equal((await parsed.json()).action,'reply');
assert.equal((await call({...plan('x'),alternatives:['a','b','c']})).status,400);
const garbledVpn = {...plan('выключи ви пен через хаб'),vpn_control:true,
 apps:[...apps,{id:6,name:'Happ'},{id:7,name:'Gaming Hub'}]};
model = {action:'vpn_disable', app_id:6};
assert.deepEqual(await (await call(garbledVpn)).json(),{
 protocol:2,action:'vpn_disable',app_id:6,target:'',value:'',reply:'',vpn_control:true
});
assert.match(sent.messages[0].content,/Never claim the state has changed/);
assert.match(sent.messages[0].content,/выключи ви пен через хаб/);
assert.equal(JSON.parse(sent.messages.at(-1).content).command,garbledVpn.command);
assert.equal((await (await call({...garbledVpn,vpn_control:false})).json()).action,'reply');
model = {action:'vpn_disable',app_id:99};
assert.equal((await (await call(garbledVpn)).json()).action,'reply');
model = {action:'vpn_disable',app_id:6,value:'extra'};
assert.equal((await (await call(garbledVpn)).json()).action,'reply');
model = {action:'vpn_enable',app_id:null};
assert.equal((await (await call({...garbledVpn,command:'включи VPN'})).json()).action,'vpn_enable');
const draftInput = {...plan('Открой Ozon, нажми Поиск и введи пылесос'),command_sequences:true,draft_sequences:true};
model = {action:'sequence',app_id:1,steps:[{action:'open_app'},{action:'click',target:'Поиск'},
 {action:'fill',target:'Поиск',value:'пылесос'}]};
assert.equal((await (await call(draftInput)).json()).steps.at(-1).action,'fill');
assert.match(sent.messages[0].content,/fill may be the final step only/);
assert.equal((await (await call({...draftInput,draft_sequences:false})).json()).action,'reply');
model.steps.push({action:'click',target:'Оплатить'});
assert.equal((await (await call(draftInput)).json()).action,'reply');
const filteredAction = JSON.stringify({action:'open_app',app_id:1});
for (const finish of ['content_filter','tool_calls','insufficient_system_resource','unknown']) {
  upstreamResponses.push(responseWith(filteredAction, finish), responseWith(filteredAction, finish));
  assert.equal((await (await call(plan('Открой Озон'))).json()).action,'reply',finish);
}
console.log('Worker v2: mock/protocol checks passed (not live DeepSeek).');

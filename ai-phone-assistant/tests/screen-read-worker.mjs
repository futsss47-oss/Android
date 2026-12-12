import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
const file = process.argv[2] ?? new URL('../deepseek-proxy/worker.js', import.meta.url);
const source = await readFile(file);
const {default: worker} = await import('data:text/javascript;base64,' + source.toString('base64'));
const env = {ASSISTANT_ACCESS_TOKEN:'fixture', DEEPSEEK_API_KEY:'mock'};
let replied, sent;
globalThis.fetch = async (_url, request) => {
 sent = JSON.parse(request.body);
 return Response.json({choices:[{finish_reason:'stop',message:{content:JSON.stringify(replied)}}]});
};
const ask = async (command, extras = {}) => {
 const body = {protocol:2,screen_read:true,apps:[],history:[],current:null,command,...extras};
 const response = await worker.fetch(new Request('https://fixture.test/command',{
   method:'POST',headers:{authorization:'Bearer fixture'},body:JSON.stringify(body)
 }),env);
 return response.json();
};
for (const [text,target] of [
 ['Какие кнопки ты видишь?','controls'],['Что ты видишь на экране?','content'],['Где тут поиск?','search'],
 ['Прочитай, что написано','content'],['Подскажи, какие кнопки здесь доступны?','controls']
]) {
 replied = {action:'read_screen',app_id:null,target,value:'',reply:''};
 const output = await ask(text, {screenshot:'secret-image',ocr:'secret-ocr',screen_text:'secret-screen',labels:['secret-label']});
 assert.deepEqual(output,{protocol:2,action:'read_screen',app_id:null,target,value:'',reply:''});
 assert.equal(JSON.parse(sent.messages.at(-1).content).command, text);
 assert.doesNotMatch(JSON.stringify(sent),/secret-(?:image|ocr|screen|label)/);
}
const safe = {action:'read_screen',app_id:null,target:'controls',value:'',reply:''};
for (const changed of [{steps:[]},{app_id:0},{target:'click'},{value:'danger'},{reply:'content'},{argument:'2'}]) {
 replied = {...safe,...changed};
 assert.equal((await ask('Какие кнопки ты видишь?')).action,'reply');
}
replied = safe;
assert.equal((await ask('Какие кнопки ты видишь?',{screen_read:false})).action,'reply');
assert.equal((await ask('Введи текст какие кнопки ты видишь')).action,'reply');
assert.equal((await ask('Включи VPN')).action,'reply');
for (const bad of ['Можешь не читать экран?', 'Можешь открыть поиск?', 'Найди на Ozon экран для телефона',
 'Найди на Wildberries кнопки для рубашки', 'Покажи экран для телефона на Ozon']) {
 assert.equal((await ask(bad)).action,'reply');
}
replied = {action:'sequence',app_id:1,steps:[
 {action:'open_app'},{action:'click',target:'Поиск'},{action:'fill',target:'Поиск',value:'экран для телефона'}]};
assert.equal((await ask('Найди на Ozon экран для телефона',{apps:[{id:1,name:'Ozon'}],command_sequences:true,draft_sequences:true})).action,'sequence');
assert.equal((await ask('Какие кнопки ты видишь и нажми вторую')).action,'reply');
replied = {action:'sequence',app_id:1,steps:[{action:'open_app'},{action:'read_screen',target:'controls'}]};
assert.equal((await ask('Открой тест и прочти экран',{apps:[{id:1,name:'тест'}],command_sequences:true})).action,'reply');
console.log('0.9.16 Worker: 5 standalone read intents, no screenshot/OCR/labels in upstream, legacy and action-shaped outputs refused');

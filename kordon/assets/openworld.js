"use strict";
// Pixel-world unit: 12 = 1 m. Keep original coordinates, indices and save format.
const UNIT=12,MIN=-23040,MAX=26112,W=MAX-MIN,H=W,LEG_W=3600,LEG_H=1452,CHUNK=384;
const SEED=340719,GRID=[-21840,-16200,-10440,-4680,536,5500,10740,16200,21720];
const COLS_X=[-21720,-16140,-11100,-5480,610,5500,10840,15960,21500];
const REGIONS=[
 [-17120,-10600,"Сосновый бор","woods"],[-5350,-10550,"Лесопилка","mill"],[5490,-10630,"Каменка","town"],[15950,-10580,"Карьер","quarry"],
 [-16200,-4670,"Дальние дачи","dacha"],[-5430,-4700,"Урочище Берёзовка","woods"],[5560,-4670,"Дорожный пост","post"],[16020,-4690,"Водонапорная станция","water"],
 [-16200,535,"Старая пасека","dacha"],[-5530,530,"Озёрный посёлок","town"],[5480,540,"Луговая","dacha"],[15970,535,"Районная промзона","mill"],
 [-16190,5530,"Озёрная пристань","water"],[-5450,5510,"Тепличная ферма","farm"],[5450,5495,"Просека","woods"],[15920,5520,"Полевой госпиталь","post"],
 [-16100,10900,"Метеостанция","post"],[-5480,10825,"Лесной хутор","dacha"],[5450,10760,"Южный разъезд","mill"],[15960,10850,"Заброшенная турбаза","town"],
 [-16190,16185,"Сторожка лесничества","woods"],[-5430,16195,"Линия ЛЭП","post"],[5480,16190,"Речная слобода","water"],[15960,16180,"Дальний элеватор","farm"],
 [-16100,21720,"Дальний склад · 02","mill"],[-5510,21700,"Дальнее село","town"],[5500,21720,"Угольный тупик","quarry"],[15960,21720,"Вышка связи","post"],
 [-16140,-21840,"Северный перевал","post"],[610,-21840,"Зимняя метеостанция","post"],[10840,-21840,"Кедровый кордон","woods"],[15960,-16200,"Старая шахта","quarry"],[-5480,-16200,"Станция Белая","water"]
].map(([x,y,name,type])=>[COLS_X.reduce((a,b)=>Math.abs(b-x)<Math.abs(a-x)?b:a),GRID.reduce((a,b)=>Math.abs(b-y)<Math.abs(a-y)?b:a),name,type]);
const REGION_NAMES={woods:["Сторожка","Дровяник","Склад лесника"],mill:["Ремонтный цех","Склад деталей","Контора","Диспетчерская"],town:["Продуктовый","Амбулатория","Жилой дом","Почтовое отделение"],quarry:["Будка охраны","Насосная карьера","Склад инструмента"],dacha:["Дачный дом","Сарай","Колодезная"],post:["Пост связи","Пункт помощи","Склад снаряжения"],water:["Рыбацкий дом","Насосная","Мастерская"],farm:["Семенная","Теплица","Хозяйский дом","Фермерский склад"]};
const oldMark=(x,y)=>x>=0&&y>=0&&x<LEG_W&&y<LEG_H;
const rng=(x,y,n=0)=>{let a=Math.imul(x|0,1831565813)^Math.imul(y|0,1597334677)^Math.imul(n+SEED,76139383);a=Math.imul(a^(a>>>13),0x5bd1e995);return ((a^(a>>>15))>>>0)/4294967296};
function biomeAt(x,y){
 if(oldMark(x,y))return "legacy";
 const r=nearestRegion(x,y,650);if(r)return r[3];
 const wave=.58*Math.sin(x*.00065+y*.00033)+.45*Math.sin(y*.00092-x*.00013)+.18*Math.cos((x-y)*.0021);
 return wave>.40?"field":"woods";
}
function nearestRegion(x,y,max=Infinity){let best=null,d=max*max;for(const r of REGIONS){const q=(x-r[0])**2+(y-r[1])**2;if(q<d){best=r;d=q}}return best}
const roadY=GRID,roadX=COLS_X;
function roadAt(x,y,width=42){
 if(oldMark(x,y))return y>=490&&y<=584;
 return roadY.some(v=>Math.abs(v-y)<=width)||roadX.some(v=>Math.abs(v-x)<=width);
}
const oldRiver=y=>y>=0&&y<LEG_H;
function streamX(y){return 2312+(oldRiver(y)?0:Math.sin(y*.00023)*Math.min(1250,Math.abs(y-(y<0?0:LEG_H))*.46))}
function bridgeAt(y,r=0){return roadY.some(v=>Math.abs(v-y)+r<=48);}
function waterAt(x,y,r=0){
 if(oldRiver(y))return false; // original campaign geometry owns its two crossings
 return Math.abs(x-streamX(y))<72+r&&!bridgeAt(y,r);
}
const DISTRICT_IDS=["n-pine", "n-sawmill", "n-kamenka", "n-quarry", "n-dacha", "n-berezovka", "n-road-post", "n-tower-water", "r-apiary", "r-lake-village", "r-lugovaya", "r-industry", "s-pier", "s-farm", "s-clearing", "s-field-clinic", "s-weather", "s-hamlet", "s-rail", "s-camp", "far-warden", "far-power", "far-slab", "far-silo", "far-depot", "far-village", "far-coal", "far-radio", "north-pass", "north-weather", "north-cedar", "north-mine", "north-belaya"];
const outBuildings=[];
REGIONS.forEach(([x,y,district,style],r)=>{
 const labels=REGION_NAMES[style],n=style==="woods"?3:style==="town"||style==="mill"?7:5;
 for(let i=0;i<n;i++){
  const lane=i%4,side=i<4?-1:1,offset=[-352,-144,144,352][lane];
  const sz=style==="mill"||style==="quarry"||style==="farm"?24:0;
  const w=Math.round(110+sz+rng(r,i,1)*(45+sz)),h=Math.round(83+rng(r,i,2)*41);
  const localName=labels[i%labels.length]+(i>=labels.length?" · "+(1+Math.floor(i/labels.length)):"");
  const loot=i===0?[3,1,1,2]:i===1?[1,2,2,1]:[1+Math.floor(rng(r,i,3)*3),1+Math.floor(rng(r,i,4)*2),i%2,1];
  outBuildings.push({stableId:"d:"+DISTRICT_IDS[r]+"/plot-"+(i+1),x:x+offset-w/2,y:y+side*(170+lane%2*37)-h/2,w,h,name:localName,kind:style,loot,district,style:((r+i)%4),region:r});
 }
});
const floorCache=new Map(),fixtureCache=new Map();
const chunkKey=(x,y)=>Math.floor(x/CHUNK)+","+Math.floor(y/CHUNK);
function rangeChunks(x,y,w,h,fn){
 for(let iy=Math.floor(y/CHUNK);iy<=Math.floor((y+h)/CHUNK);iy++)
 for(let ix=Math.floor(x/CHUNK);ix<=Math.floor((x+w)/CHUNK);ix++)fn(ix,iy);
}
function chunkFixtures(ix,iy){
 const key=ix+","+iy;
 let a=fixtureCache.get(key);if(a)return a;
 const x=ix*CHUNK,y=iy*CHUNK;
 const biome=biomeAt(x+CHUNK*.5,y+CHUNK*.5);
 a={trees:[],ground:[],prop:[],biome};
 const near=outBuildings.filter(b=>b.x+b.w>x-64&&b.y+b.h>y-64&&b.x<x+CHUNK+64&&b.y<y+CHUNK+64);
 const lot=biome==="woods"?35:biome==="field"||biome==="farm"?9:15;
 for(let i=0;i<lot;i++){
  const px=x+rng(ix,iy,10+i*3)*CHUNK,py=y+rng(ix,iy,11+i*3)*CHUNK,n=rng(ix,iy,12+i*3);
  if(oldMark(px,py)||roadAt(px,py,81)||waterAt(px,py,28)||near.some(b=>px>b.x-48&&py>b.y-55&&px<b.x+b.w+45&&py<b.y+b.h+85))continue;
  a.trees.push({x:px,y:py,r:20+n*26,t:n>.60?0:n>.34?1:2,seed:Math.floor(n*31779)});
 }
 for(let i=0;i<34;i++){
  const px=x+rng(ix,iy,210+i*3)*CHUNK,py=y+rng(ix,iy,211+i*3)*CHUNK,n=rng(ix,iy,212+i*3);
  if(!oldMark(px,py)&&!roadAt(px,py,49)&&!waterAt(px,py,10))a.ground.push({x:px,y:py,r:4+n*21,t:i%5,seed:Math.floor(n*31779)});
 }
 for(let i=0;i<5;i++){
  const px=x+rng(ix,iy,530+i*3)*CHUNK,py=y+rng(ix,iy,531+i*3)*CHUNK;
  if(!oldMark(px,py)&&!roadAt(px,py,58)&&!waterAt(px,py,12)&&!near.some(b=>px>b.x-14&&py>b.y-14&&px<b.x+b.w+14&&py<b.y+b.h+52))a.prop.push({x:px,y:py,t:(ix+iy+i)%4});
 }
 if(fixtureCache.size>=320)fixtureCache.delete(fixtureCache.keys().next().value);
 fixtureCache.set(key,a);return a;
}
function worldBlocked(x,y,r){
 if(x-r<MIN||y-r<MIN||x+r>MAX||y+r>MAX||waterAt(x,y,r))return true;
 if(oldMark(x,y))return false;
 let hit=false;rangeChunks(x-11-r,y-11-r,22+2*r,22+2*r,(ix,iy)=>{
  if(!hit)hit=chunkFixtures(ix,iy).trees.some(t=>(t.x-x)**2+(t.y-y)**2<(r+3.4)**2);
 });return hit;
}
function worldSite(x,y){const r=nearestRegion(x,y,600);return r?r[2].toUpperCase():oldMark(x,y)?null:"ЛЕСНОЙ РАЙОН"}
function roamText(){
 if(s.hidden>=0)return "Внутри · осмотри мебель или выход";
 if(s.waypoint){const d=dist(s.p,s.waypoint),a=Math.atan2(s.waypoint.y-s.p.y,s.waypoint.x-s.p.x),icon=d<22?"◆":["→","↘","↓","↙","←","↖","↑","↗"][(Math.round(a/(Math.PI/4))+8)%8];return icon+" "+s.waypoint.name+" · "+Math.round(d/UNIT)+" м";}
 const n=nearestRegion(s.p.x,s.p.y);return n?n[2]+" · "+Math.round(Math.hypot(n[0]-s.p.x,n[1]-s.p.y)/UNIT)+" м":"Свободная вылазка";
}
const RADIO_NOTES=[
 "Запись связи: «Пока есть топливо, оставляйте маяк включённым только после заката».",
 "На полях карты: «По старой дороге тихо. На трассе всё слышно до реки».",
 "В журнале дежурного отмечена переправа; последний автобус до посёлка не дошёл.",
 "Записка из рюкзака: «Если вернусь поздно — не жгите свет во дворе»."
];
function regionActions(near){
 const i=nearestRegion(s.p.x,s.p.y,75);if(!i)return;
 near({x:i[0]+37,y:i[1]+57},"Читать заметку",()=>say(RADIO_NOTES[REGIONS.indexOf(i)%RADIO_NOTES.length]),33);
 if(i[3]==="water"||i[3]==="farm"){
  near({x:i[0]-42,y:i[1]+65},"Набрать воду",()=>{
   s.sat=Math.min(100,s.sat+12);say("Вода · силы восстановлены");
  },30);
 }
}
// Spatially local AI: visits create persistent sightings; off-area infected stop simulating.
function populateRoam(){
 if(oldMark(s.p.x,s.p.y)||s.hidden>=0)return;
 const ix=Math.floor(s.p.x/CHUNK),iy=Math.floor(s.p.y/CHUNK),radius=s.drive?2:1,boxes=solidBase();
 for(let cy=iy-radius;cy<=iy+radius;cy++)for(let cx=ix-radius;cx<=ix+radius;cx++){
  const key=cx+","+cy;if(s.visited[key])continue;s.visited[key]=1;
  const region=nearestRegion((cx+.5)*CHUNK,(cy+.5)*CHUNK,570);
  const count=region?1+Math.floor(rng(cx,cy,1777)*3):rng(cx,cy,1779)>.52?1:0;
  for(let i=0;i<count;i++){
   const x=(cx+.08+rng(cx,cy,177+i*3)*.84)*CHUNK,y=(cy+.08+rng(cx,cy,178+i*3)*.84)*CHUNK;
   if(!oldMark(x,y)&&Math.hypot(x-s.p.x,y-s.p.y)>80&&!blocked(x,y,8,boxes))s.z.push({x,y,ang:rng(cx,cy,179+i*3)*6.28,hp:1});
  }
 }
}

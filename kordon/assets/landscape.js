"use strict";
const regionsPaint={
 legacy:["#64715b","#4d5b45"],woods:["#53644a","#3d533d"],field:["#777853","#676b47"],
 mill:["#747263","#595b52"],quarry:["#7c8075","#696b62"],town:["#6d725a","#58614d"],
 dacha:["#6b7556","#556447"],post:["#686e60","#4c5d53"],water:["#607655","#4e6451"],farm:["#85805d","#696447"]
};
const rotColors=[
 ["#754e36","#aa7756","#c69873","#54382c"],
 ["#56675b","#798d79","#9aab8f","#3b4e45"],
 ["#747267","#a29e8b","#bbb29b","#56554e"],
 ["#4c565f","#70818b","#93a2a3","#343f48"]
];
const treeSprites=[];
function pineSprite(v){
 if(treeSprites[v])return treeSprites[v];
 const cv=document.createElement("canvas");cv.width=cv.height=128;
 let t=cv.getContext("2d");t.translate(64,64);
 oval(t,7,10,42,37,"#1b2b2490");oval(t,0,0,43,41,"#243e31");
 const palette=v%2?["#2b4539","#395744","#54705a","#759078","#294638"]:["#273d2c","#3e5840","#587251","#839270","#304936"];
 for(let k=0;k<6;k++){
  const d=43-k*5.2;
  for(let i=0;i<14;i++){
   const a=(i+k*.47)*Math.PI*2/14,p=rng(i,k,320+v);
   const cx=Math.cos(a)*d*(.66+p*.32),cy=Math.sin(a)*d*(.67+p*.3);
   poly(t,[[cx,cy],[cx-Math.cos(a-.62)*(16+k),cy-Math.sin(a-.62)*(16+k)],[cx*.52,cy*.52],[cx-Math.cos(a+.50)*(13+k),cy-Math.sin(a+.50)*(13+k)]],palette[(k+i)%palette.length]);
   line(t,cx,cy,cx*.51,cy*.51,"#c1d9a327",.72);
  }
 }
 for(let j=0;j<270;j++){const h=rng(v,j,4004),ang=j*2.399,d=40*Math.sqrt(h);const xx=Math.cos(ang)*d,yy=Math.sin(ang)*d;line(t,xx,yy,xx-Math.cos(ang)*2.2,yy-Math.sin(ang)*2.2,j%2?"#aec58c61":"#253c31a4",.7);}
 oval(t,-1,-2,7,7,palette[3]);oval(t,0,-1,2.4,2.8,"#a4a287");
 treeSprites[v]=cv;return cv;
}
const brushSprites=[];
function brushSprite(index){
 if(brushSprites[index])return brushSprites[index];
 const c=document.createElement("canvas");c.width=c.height=128;const t=c.getContext("2d");t.translate(64,64);
 const colors=["#494e38","#636442","#74784e","#8a855c","#52613e"];
 for(let j=0;j<90;j++){const h=rng(index,j,209),a=j*2.399,d=41*Math.sqrt(h),rx=5+rng(j,index,703)*13;oval(t,Math.cos(a)*d,Math.sin(a)*d,rx,rx*.75,colors[(j+index)%5]);}
 for(let j=0;j<260;j++){const h=rng(index,j,213),a=j*2.399,d=49*Math.sqrt(h),r=1+rng(j,index,709)*2.2;oval(t,Math.cos(a)*d,Math.sin(a)*d,r,r*.75,j%2?"#cfaf6b45":"#34453277");}
 brushSprites[index]=c;return c;
}
function patchTrees(t,trees,cx,cy){
 for(const a of trees){
  const softened=(a.x-cx)**2+(a.y-cy)**2<32**2;
  const r=a.r;oval(t,a.x+9,a.y+12,r*.75,r*.44,"#20292357");oval(t,a.x,a.y,4,4,"#645b45");
  t.save();if(softened)t.globalAlpha=.44;t.translate(a.x,a.y);t.rotate((a.seed%628)/100);
  if(a.t===0){
   t.drawImage(art.birch,-r,-r,r*2,r*2);
  }else if(a.t===1){
   t.drawImage(pineSprite(a.seed%2),-r*1.25,-r*1.25,r*2.5,r*2.5);
  }else{
   t.drawImage(brushSprite(a.seed%5),-r*1.12,-r*1.12,r*2.24,r*2.24);
  }
  t.restore();
 }
}
function tile(ix,iy){
 const key=ix+","+iy;
 let cv=floorCache.get(key);
 if(cv){floorCache.delete(key);floorCache.set(key,cv);return cv}
 const x=ix*CHUNK,y=iy*CHUNK,contents=chunkFixtures(ix,iy),tints=regionsPaint[contents.biome];
 cv=document.createElement("canvas");cv.width=cv.height=CHUNK;
 const t=cv.getContext("2d",{alpha:false});t.translate(-x,-y);
 const pattern=t.createPattern(art.grass,"repeat");if(pattern)pattern.setTransform(new DOMMatrix().scale(.46));
 rect(t,x,y,CHUNK,CHUNK,pattern||tints[0]);t.globalCompositeOperation="multiply";rect(t,x,y,CHUNK,CHUNK,tints[0]+"93");t.globalCompositeOperation="source-over";
 if(contents.biome==="field"||contents.biome==="farm"){
  t.save();t.strokeStyle="#b5ac612c";t.lineWidth=1.5;
  for(let j=-CHUNK;j<CHUNK*2;j+=13)line(t,x+j,y,x+j+91,y+CHUNK,"#c4b26b35",1.3);
  t.restore();
 }
 for(const a of contents.ground){
  const c=[tints[1]+"61","#bdb17a2e","#b5905b50","#94825d6b","#182e2350"][a.t];
  oval(t,a.x,a.y,a.r*1.18,a.r*.68,c);
  if(a.t===1||a.t===2)for(let k=0;k<5;k++)line(t,a.x+(k-2)*3,a.y,a.x+(k-2)*3.2-.5,a.y-(k%3+2),k%2?"#b8a26986":"#c5bf8c66",.7);
 }
 for(let i=0;i<160;i++){
  const px=x+rng(ix,iy,650+i*2)*CHUNK,py=y+rng(ix,iy,651+i*2)*CHUNK;
  oval(t,px,py,i%6===0?2.2:1.04,i%4===0?1.6:.6,["#ece0aa45","#b98c4c56","#2b392960","#b7b17b56"][i%4]);
 }
 // River and shoals follow the same coordinates used by movement.
 if(x+CHUNK>minStream(y)-100&&x<maxStream(y)+100){
  function stripe(half,color){
   t.beginPath();for(let j=y-6;j<=y+CHUNK+6;j+=3){const px=streamX(j)-half;if(j===y-6)t.moveTo(px,j);else t.lineTo(px,j)}
   for(let j=y+CHUNK+6;j>=y-6;j-=3)t.lineTo(streamX(j)+half,j);
   t.closePath();t.fillStyle=color;t.fill()
  }
  stripe(94,"#81745d");stripe(83,"#a09977");stripe(74,"#6f8a78");stripe(59,"#4f7772");stripe(40,"#3d6261");stripe(25,"#385a5b");
  for(let j=y-10;j<y+CHUNK+6;j+=4){
   for(const side of [-1,1]){
    const f=rng(ix,j,733+side),xx=streamX(j)+side*(72+f*20),shade=f>.7?"#a8a78b":"#656e55";
    if(f<.21){const rx=.8+f*16;oval(t,xx,j,rx,rx*.62,"#33413870");oval(t,xx-1,j-1,rx*.75,rx*.5,shade);}
    if(f>.66){for(let z=0;z<3;z++)line(t,xx+z,j,xx+z+side*(4-z),j-(z+2)*2,"#b5a16f97",.66);}
   }
  }
  for(let j=y+2;j<y+CHUNK;j+=13){
   const sx=streamX(j)+rng(ix,j,908)*133-67,l=5+rng(ix,j,909)*19;
   line(t,sx,j,sx+3,j+l,"#b6d2b368",.76);
   line(t,sx-4,j+2,sx,j+l+4,"#294d4b8f",.66);
  }
 }
 function street(v,horizontal,primary){
  const left=horizontal?x:v-45,top=horizontal?v-45:y,w=horizontal?CHUNK:90,h=horizontal?90:CHUNK;
  rect(t,left-5,top-5,w+10,h+10,"#97876a");rect(t,left,top,w,h,primary?"#525953":"#716c5a");
  if(primary){
   t.save();t.globalAlpha=.57;const p=t.createPattern(art.asphalt,"repeat");if(p)p.setTransform(new DOMMatrix().scale(.52));rect(t,left,top,w,h,p||"#565450");t.restore();
  }else{
   for(const off of [-13,13])if(horizontal)line(t,x,v+off,x+CHUNK,v+off,"#a59a7d60",16);else line(t,v+off,y,v+off,y+CHUNK,"#a59a7d60",16);
  }
  const base=(horizontal?x:y),limit=base+CHUNK;
  for(let j=Math.floor(base/73)*73;j<limit;j+=73){
   if(primary){if(horizontal)rect(t,j,v-1,24,2,"#d4c39390");else rect(t,v-1,j,2,24,"#d4c39390");}
   const d=((j%9)+9)%9;
   if(horizontal){line(t,j,v+26,j+8,v+24+d,"#292e286f",1);line(t,j+19,v-29,j+36,v-22,"#8d8a6e53",1);}
   else{line(t,v+24,j,v+26+d,j+7,"#292e286f",1);line(t,v-29,j+19,v-23,j+33,"#8d8a6e53",1);}
  }
 }
 roadY.forEach((v,i)=>{if(v<y-54||v>y+CHUNK+54)return;street(v,true,i%2===0||v===536);
  const sx=streamX(v);
  if(sx+138>x&&sx-138<x+CHUNK&&!oldRiver(v)){
   rect(t,sx-96,v+43,192,11,"#182e326c");rect(t,sx-126,v-45,252,90,"#5a6660");
   t.save();t.globalAlpha=.66;const deck=t.createPattern(art.asphalt,"repeat");if(deck)deck.setTransform(new DOMMatrix().scale(.48));rect(t,sx-124,v-44,248,88,deck||"#52615a");t.restore();
   for(let xx=sx-120;xx<sx+126;xx+=13){line(t,xx,v-45,xx,v+45,"#8184797a",.8);rect(t,xx,v-49,3,7,"#b0a994");rect(t,xx,v+41,3,7,"#b0a994")}
   line(t,sx-126,v-46,sx+126,v-46,"#adb7aa",3);line(t,sx-126,v+45,sx+126,v+45,"#adb7aa",3);
  }
 });
 roadX.forEach((v,i)=>{if(v>=x-55&&v<x+CHUNK+55)street(v,false,i%2===0)});
 for(const q of outBuildings){
  if(q.x+q.w+55<x||q.y+q.h+135<y||q.x-45>x+CHUNK||q.y-45>y+CHUNK)continue;
  const urban=q.kind==="mill"||q.kind==="quarry"||q.kind==="town"||q.kind==="post";
  const ground=t.createPattern(art[urban?"asphalt":"earth"],"repeat");if(ground)ground.setTransform(new DOMMatrix().scale(.45));
  t.save();t.globalAlpha=.72;rect(t,q.x-15,q.y-15,q.w+30,q.h+26,ground||"#7f7859");t.restore();
  const ex=q.x+q.w*.5,ey=q.y+q.h;
  for(const off of [-6,6])line(t,ex+off,ey,ex+off+1,ey+56,ground||"#a39471",13);
  for(let k=0;k<11;k++){const kx=q.x+(q.w+17)*rng(q.region,k,660),ky=ey+4+40*rng(q.region,k,665);oval(t,kx,ky,1.9,1.1,k%2?"#ae9b6b":"#455044");}
  if(q.kind==="farm"){
   for(let f=0;f<6;f++)rect(t,q.x-34,q.y-12+f*16,14,9,f%2?"#586e49":"#6c634b");
  }
  for(let d=0;d<6;d++){
   const xx=q.x-14+(q.w+26)*rng(q.region,d,923),yy=q.y+q.h+9+rng(q.region,d,931)*26;
   oval(t,xx,yy,7,3,"#273c2c50");
  }
 }
 if(floorCache.size>=44){let k=floorCache.keys().next().value;const old=floorCache.get(k);old.width=1;old.height=1;floorCache.delete(k)}
 floorCache.set(key,cv);return cv;
}
function minStream(y){return Math.min(streamX(y),streamX(y+CHUNK*.5),streamX(y+CHUNK));}
function maxStream(y){return Math.max(streamX(y),streamX(y+CHUNK*.5),streamX(y+CHUNK));}
function outdoor(c,cx,cy,vw,vh){
 rangeChunks(cx,cy,vw,vh,(i,j)=>{if(i*CHUNK>=30&&j*CHUNK>=30&&(i+1)*CHUNK<=LEG_W-30&&(j+1)*CHUNK<=LEG_H-30)return;c.drawImage(tile(i,j),i*CHUNK,j*CHUNK)});
}
function visible(b,x,y,w,h,pad=0){return b.x+(b.w||0)>x-pad&&b.y+(b.h||0)>y-pad&&b.x<x+w+pad&&b.y<y+h+pad}
function roofSprite(c,b,opacity=1){
 const {x,y,w,h}=b;
 const tone=rotColors[b.style??(["farm","home","clinic"].includes(b.kind)?0:b.kind==="garage"?3:2)];const center=y+h*.46;
 c.save();c.globalAlpha=opacity;
 rect(c,x+6,y+9,w+8,h+10,"#19241b64");rect(c,x+4,y+h-3,w,7,"#272a22a0");
 rect(c,x-4,y-4,w+8,h+7,tone[3]);rect(c,x-2,y-2,w+4,h*.47,tone[1]);rect(c,x-2,center,w+4,h*.54+1,tone[0]);
 c.save();c.globalAlpha=opacity*.28;const roof=art.roof;c.drawImage(roof,roof.width*.11,roof.height*.18,roof.width*.46,roof.height*.64,x-2,y-2,w+4,h+4);c.restore();
 for(let i=x+1;i<x+w;i+=6.5){line(c,i,y-2,i,y+h+2,"#242b264e",.85);line(c,i+1,y-2,i+1,y+h+3,"#e4d7b635",.8);}
 line(c,x-4,center,x+w+4,center,tone[2],2.2);line(c,x-4,y+h+2,x+w+4,y+h+2,"#c4b89771",1.4);
 const pipeX=x+w*.74,pipeY=y+h*.27;
 if(b.kind==="mill"||b.kind==="quarry"||b.kind==="pump"||b.kind==="water"){
  for(const off of [-13,9]){rect(c,pipeX+off-3,pipeY-7,12,15,"#29373074");rect(c,pipeX+off-5,pipeY-9,11,14,"#7f8c87");line(c,pipeX+off-4,pipeY-7,pipeX+off+4,pipeY-7,"#bcbdb0",.8);}
 }else{
  rect(c,pipeX-2,pipeY+4,11,17,"#2b2c276b");rect(c,pipeX-4,pipeY-2,9,13,"#b18a69");rect(c,pipeX-3,pipeY-1,7,5,"#544c3e");
 }
 if(b.kind==="farm"){
  let k=x+16,l=y+h*.62;rect(c,k,l,21,16,"#413a30");rect(c,k+2,l+2,16,12,"#9f785277");
 }
 c.restore();
}
function porch(c,b){
 const x=b.x+b.w/2,y=b.y+b.h;
 rect(c,x-21,y-2,42,16,"#292e2370");rect(c,x-19,y-2,38,12,"#746550");
 for(let i=-16;i<=17;i+=4)line(c,x+i,y-1,x+i,y+9,"#ad96705a",.9);
 for(let i=0;i<3;i++){rect(c,x-9-i,y+8+i*2,18+i*2,2,"#9b8767");}
 rect(c,x-15,y-2,30,3,"#b1aa7f");
 if(b.kind==="mill"||b.kind==="quarry"||b.kind==="depot"){
  for(const v of [-1,1]){rect(c,x+v*34-6,y+1,12,8,"#67614e");line(c,x+v*34-4,y+2,x+v*34+3,y+6,"#ad9f79",.85);}
 }else{
  for(const v of [-1,1]){oval(c,x+v*23,y+5,4,3,"#3c4938");oval(c,x+v*24,y+4,2.4,2,"#908455");}
 }
}
function materialYard(x,y,w,h,region){
 const c=ctx;
 if(region.type==="mill"||region.type==="quarry"){
  rect(c,x-112,y-96,w+30,h+20,region.type==="quarry"?"#908879":"#6c6d5f");
  for(let i=0;i<8;i++){
   const xx=x-103+i*17,yy=y-77+(i%3)*16;
   if(region.type==="mill"){
    for(let k=0;k<4;k++){rect(c,xx+k*3,yy-9,3,19,"#9c7951");oval(c,xx+k*3+1,yy+11,1.3,1.2,"#cfab79")}
   }else{oval(c,xx,yy,7,5,"#545b54");oval(c,xx-2,yy-2,4,3,"#a5a18e")}
  }
 }else if(region.type==="water"){
  for(let i=0;i<4;i++){const xx=x-102+i*14;oval(c,xx,y-52,6,16,"#7e7259");oval(c,xx,y-52,4,13,"#374a45");}
  line(c,x-116,y-69,x-57,y-69,"#b4b095",3);
 }else if(region.type==="farm"){
  for(let i=0;i<5;i++){
   const xx=x-110+i*16;rect(c,xx,y-91,12,60,"#57523e");
   for(let k=0;k<5;k++)oval(c,xx+5,y-84+k*10,3.8,2,"#828b4f");
  }
 }else if(region.type==="post"){
  rect(c,x-82,y-81,49,44,"#747b6c");line(c,x-57,y-75,x-76,y-42,"#b8b894",2);line(c,x-57,y-75,x-37,y-41,"#272f2b",3);
  line(c,x-75,y-42,x-36,y-42,"#848f81",1);
 }else{
  for(let i=0;i<4;i++){const xx=x-92+i*14;rect(c,xx,y-72,11,20,"#87765a");line(c,xx+1,y-71,xx+10,y-53,"#c7af795f",.7);}
 }
}
function districtLights(cx,cy,vw,vh){
 for(const [x,y,,type] of REGIONS){if(Math.abs(x+37-s.p.x)>vw*.70||Math.abs(y+57-s.p.y)>vh*.80)continue;const lx=x+37,ly=y+52;nightGlow(lx,ly,67,type==="quarry"?"#ffc873":"#ffcf93");oval(ctx,lx,ly,3,2.1,"#fff8de");}
}
function designDistrict(cx,cy,vw,vh){
 for(const r of REGIONS){
  const [x,y,name,type]=r;
  if(x<cx-140||x>cx+vw+140||y<cy-145||y>cy+vh+145)continue;
  materialYard(x,y,146,52,{type});line(ctx,x+37,y+59,x+37,y+73,"#493c32",2);
  rect(ctx,x+29,y+55,16,9,"#463a2a");rect(ctx,x+30,y+55,14,6,"#caab73");
  if(type==="water"||type==="farm"){oval(ctx,x-42,y+65,8,7,"#53594e");oval(ctx,x-43,y+64,5,4,"#b1bbac");oval(ctx,x-43,y+64,3,2.2,"#416f70");}
  if(dist(s.p,{x:x+37,y:y+57})<115)label(x+44,y+49,name,"#b4c399");
 }
}
function nightGlow(x,y,r,color="#ffd399"){
 const l=ctx.createRadialGradient(x,y,1,x,y,r);l.addColorStop(0,color+"c2");l.addColorStop(.35,color+"6d");l.addColorStop(1,color+"00");ctx.save();ctx.globalCompositeOperation="screen";oval(ctx,x,y,r,r*.82,l);ctx.restore();
}
function detailsOnTop(cx,cy,vw,vh){
 rangeChunks(cx-49,cy-49,vw+98,vh+98,(i,j)=>{
  const o=chunkFixtures(i,j);
  for(const p of o.prop)if(visible(p,cx,cy,vw,vh,18))scrap(ctx,p.x,p.y,Math.abs(p.t%3));
  patchTrees(ctx,o.trees.filter(a=>visible(a,cx,cy,vw,vh,45)),s.p.x,s.p.y);
 });
}

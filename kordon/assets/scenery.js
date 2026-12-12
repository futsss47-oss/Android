"use strict";
function riverScene(){
 rect(g,2235,0,154,LEG_H,"#787957");rect(g,2240,0,144,LEG_H,"#446b69");
 const water=g.createLinearGradient(2240,0,2384,0);water.addColorStop(0,"#809585");water.addColorStop(.24,"#456d70");water.addColorStop(.6,"#34595f");water.addColorStop(1,"#779283");rect(g,2240,0,144,LEG_H,water);
 for(let i=0;i<900;i++){const x=2242+rand()*138,y=rand()*LEG_H;line(g,x,y,x+1+rand()*2,y+2+rand()*6,"#d1d9bf35",.7)}
 rect(g,2230,495,164,76,texture("asphalt",.40));for(const y of [491,572]){rect(g,2233,y,157,4,"#9ea098");for(let x=2234;x<2388;x+=17)rect(g,x,y-1,2.4,6,"#525957")}
 for(let x=2232;x<2392;x+=4)rect(g,x,873,3.8,22,x%8?"#8f7658":"#9d8769");
 for(let i=0;i<5;i++){scrap(g,1735+i*21,437+(i%2)*12,i%3)}
 path([[2401,875],[2490,827],[2570,666],[2700,558]],15);
 path([[2179,884],[2110,803],[2164,657],[2166,590]],15);
}
function busSprite(){
 const x=s.bridge?2190:2308,y=s.bridge?602:533;
 ctx.save();ctx.translate(x,y);ctx.rotate(s.bridge?.12:Math.PI/2);
 rect(ctx,-37,-11,75,25,"#252d2a88");rect(ctx,-39,-13,78,25,"#a7854a");rect(ctx,-37,-11,73,21,"#d1b582");
 for(let i=-31;i<28;i+=10){rect(ctx,i,-11,7,3,"#445857");rect(ctx,i,8,7,3,"#526367")}
 rect(ctx,29,-9,6,18,"#495958");rect(ctx,-11,-5,10,9,"#918777");rect(ctx,6,-5,9,9,"#918777");ctx.restore();
}
function renderDistrict(){
 busSprite();
 for(const [x,y] of [[2194,536],[1840,424]]){rect(ctx,x-8,y-5,16,10,"#43504a");for(let i=-4;i<5;i+=2)line(ctx,x+i,y-4,x+i,y+4,"#afada0")}
 const x=2396,y=880;poly(ctx,[[x-15,y],[x-8,y-5],[x+10,y-4],[x+14,y],[x+10,y+4],[x-8,y+5]],"#b1976d");line(ctx,x-7,y,x+9,y,"#6e5942",4);
 rect(ctx,sites.radio.x-6,sites.radio.y-3,12,7,"#655f49");line(ctx,sites.radio.x+4,sites.radio.y,sites.radio.x+9,sites.radio.y-9,"#c0c2ae");
 if(s.chapter===6&&!s.ending){label(sites.radio.x,sites.radio.y-12,"Общий эфир");label(1325,260,"Канал эвакуации");line(ctx,1320,273,1330,273,"#aba88a",2);line(ctx,1325,269,1325,277,"#b8b59f",2)}
 if(s.chapter===2)figure(sites.pump.x,sites.pump.y,1,true,-2);
 if(s.chapter>=4)figure(sites.home.x,sites.home.y,1,true,-2);
 if(s.ending)figure(sites.radio.x+14,sites.radio.y,2,true,-2);
 if(s.chapter===5)figure(sites.clinic.x,sites.clinic.y,2,true,-2);

}
function roomView(i){
 const b=buildings[i],ex=roomExit(i),sh=roomShelf(i);
 rect(ctx,b.x-2,b.y-2,b.w+4,b.h+4,"#423d32");rect(ctx,b.x+3,b.y+3,b.w-6,b.h-6,"#84745b");
 for(let y=b.y+8;y<b.y+b.h-3;y+=7)line(ctx,b.x+3,y,b.x+b.w-3,y,"#655740",1);
 rect(ctx,sh.x-16,sh.y-11,34,11,"#4c493c");for(let j=0;j<4;j++)rect(ctx,sh.x-13+j*8,sh.y-9,6,6,j%2?"#929573":"#b79967");
 rect(ctx,ex.x-10,b.y+b.h-2,20,4,"#dec684");
 label(sh.x,sh.y-17,s.looted.includes(i)?"Стеллаж":"Припасы");label(ex.x,ex.y+9,"Выход");
}
function journalMap(){
 const c=$("map"),m=c.getContext("2d");m.clearRect(0,0,c.width,c.height);
 const extent=mapLocal?1875:W,a=mapLocal?s.p.x-extent/2:MIN,b=mapLocal?s.p.y-extent/2:MIN;
 const q=Math.min(c.width,c.height)/extent,ox=(c.width-extent*q)*.5,oy=(c.height-extent*q)*.5;
 mapGeometry={a,b,q,ox,oy};$("waypointClear").disabled=!s.waypoint;
 const X=x=>ox+(x-a)*q,Y=y=>oy+(y-b)*q;
 rect(m,0,0,c.width,c.height,"#141f1b");
 rect(m,ox,oy,extent*q,extent*q,"#323d2d");
 m.save();m.beginPath();m.rect(ox,oy,extent*q,extent*q);m.clip();
 const swatch=mapLocal?135:1800;
 for(let yy=Math.floor(b/swatch)*swatch;yy<b+extent;yy+=swatch)
 for(let xx=Math.floor(a/swatch)*swatch;xx<a+extent;xx+=swatch){
  const k=biomeAt(xx+swatch*.5,yy+swatch*.5);
  rect(m,X(xx),Y(yy),swatch*q+.5,swatch*q+.5,k==="woods"?"#344739":k==="field"||k==="farm"?"#575841":"#485345");
 }
 for(let yy=Math.floor(b/2400)*2400;yy<b+extent;yy+=2400)line(m,ox,Y(yy),ox+extent*q,Y(yy),"#d5c29329");
 for(let xx=Math.floor(a/2400)*2400;xx<a+extent;xx+=2400)line(m,X(xx),oy,X(xx),oy+extent*q,"#d5c29329");
 for(let i=0;i<roadY.length;i++)line(m,ox,Y(roadY[i]),ox+extent*q,Y(roadY[i]),i%2?"#a29773":"#d4bd86",mapLocal?2:i%2?1:1.6);
 for(let i=0;i<roadX.length;i++)line(m,X(roadX[i]),oy,X(roadX[i]),oy+extent*q,i%2?"#a29773":"#d4bd86",mapLocal?2:i%2?1:1.6);
 m.beginPath();for(let i=0;i<=100;i++){const y=b+extent*i/100,x=X(streamX(y));if(i)m.lineTo(x,Y(y));else m.moveTo(x,Y(y))}m.strokeStyle="#6a9c9b";m.lineWidth=mapLocal?7:2;m.stroke();
 for(const x of buildings){if(mapLocal)rect(m,X(x.x),Y(x.y),x.w*q,x.h*q,"#d7c6a4");}
 for(const [x,y,name,type] of REGIONS){
  oval(m,X(x),Y(y),mapLocal?3:2.1,mapLocal?3:2.1,type==="mill"?"#d28e5e":type==="woods"?"#8db576":"#f2cf8a");
  if(mapLocal||["Каменка","Карьер","Лесопилка","Элеватор","Кедровый кордон","Дальнее село"].includes(name)){
   m.font=mapLocal?"19px system-ui":"19px system-ui";m.fillStyle="#ede1bf";
   const xx=X(x),ww=m.measureText(name).width;const tx=xx+ww+8>ox+extent*q?xx-ww-7:xx+7;
   m.fillText(name,Math.max(ox+2,tx),Math.max(oy+19,Y(y)-5));
  }
 }
 oval(m,X(1270),Y(260),3,3,"#ffd582");
 if(!s.openWorld){const p=route()[0];oval(m,X(p.x),Y(p.y),4,4,"#eeae60");}
 if(s.waypoint){const x=X(s.waypoint.x),y=Y(s.waypoint.y);line(m,X(s.p.x),Y(s.p.y),x,y,"#e7c5766e",1);oval(m,x,y,6,6,"#372521");oval(m,x,y,3.8,3.8,"#f1a86f");}
 m.save();m.translate(X(s.p.x),Y(s.p.y));m.rotate(s.p.ang);oval(m,0,0,11,11,"#213a35");oval(m,0,0,8.5,8.5,"#f8f2d5");
 poly(m,[[7,0],[-4,-4],[-2,0],[-4,4]],"#278477");m.restore();m.restore();
 m.font="11px system-ui";m.fillStyle="#dbcca7";m.fillText("СЕВЕР ↑",12,20);m.fillText(mapLocal?"156 м":"4,1 × 4,1 км",12,c.height-16);
 m.fillStyle="#a5ccbb";m.fillText(Math.floor(s.p.x/UNIT)+" / "+Math.floor(s.p.y/UNIT)+" м",c.width-102,c.height-16);
 const len=(mapLocal?50:1000)*UNIT*q;
 line(m,12,c.height-30,12+len,c.height-30,"#e2cb92",2);
}

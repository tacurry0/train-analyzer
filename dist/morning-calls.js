// Cold start on legacy Workers without history. Derived running intervals
// (service minute / minutes to the departure at the transfer station), from
// matching the SAME train reference in the two public station timetables.
// https://seibu.ekitan.com/norikae/timetable/station/238-18/d1?dw=0
// https://seibu.ekitan.com/norikae/timetable/station/238-1/d1?dw=0
// Checked 2026-12-29. No assumption of FIFO across local and express trains.
const intervals={
 Weekday:{
  各駅停車:'339/42 349/41 358/41 365/41 374/40 384/41 386/47 405/43 420/44 427/44 446/48 455/46 472/52 499/48 512/43 527/44 535/42 555/41 575/41 585/37 615/37 625/37 645/39 653/40',
  急行:'345/23 355/24 363/23 371/24 379/30 389/27 393/29 402/26 409/27 414/29 424/35 435/32 440/29 453/29 458/31 465/32 474/30 478/34 502/32 515/30 525/28 532/26 541/24 551/29 561/25 571/23 581/23 590/24 600/25 610/26 620/25 630/25 640/25 650/25',
  準急:'308/26 324/26 336/26 417/34 429/33 443/31 462/30 467/32 483/31 488/31 494/32 508/29 520/30 543/31',
 },
 SaturdayHoliday:{
  各駅停車:'339/38 349/38 361/37 372/36 382/36 392/36 410/38 421/37 432/39 435/44 454/43 463/40 478/39 484/42 489/44 507/40 514/43 523/40 527/40 544/42 553/39 556/45 575/36 584/38 604/40 614/39 625/38 635/37 645/39',
  急行:'344/25 356/24 366/24 378/23 388/23 398/23 408/23 418/24 428/23 438/23 442/27 450/26 460/23 469/25 491/23 501/23 511/24 520/24 529/25 537/24 541/28 551/23 558/23 561/29 572/25 581/23 590/26 602/23 610/24 620/26 631/25 640/26 651/24',
  準急:'308/26 324/26 336/26 474/27 481/27 503/27',
 },
};
export function morningCalls(line,from,to,day,source){
 if(line.id!=='Seibu.Shinjuku'||line.stops[from]?.[0]!=='Kodaira'||line.stops[to]?.[0]!=='Takadanobaba'||
    day.ymd<'2026-12-29'||day.ymd>='2027-03-13'||day.minute>=660)return [];
 const calls=[];
 for(const [kind,series] of Object.entries(intervals[day.cal])){
  for(const pair of series.split(' ')){
   const [time,span]=pair.split('/').map(Number);
   calls.push({time,kind,end:'西武新宿',arrival:time+span});
  }
 }
 // Fail closed after a timetable change or a special service. Never add a
 // future train from this reference, or claim real-time operation.
 const next=calls.filter(t=>t.time>=day.minute).sort((a,b)=>a.time-b.time).slice(0,5);
 if(next.length<4)return [];
 const current=source.filter(t=>t.time>=day.minute&&t.time<=next.at(-1).time&&
  Object.hasOwn(intervals[day.cal],t.kind)).sort((a,b)=>a.time-b.time);
 if(current.length!==next.length||next.some((t,i)=>current[i].time!==t.time||current[i].kind!==t.kind||
  current[i].end!==t.end||current[i].cancelled||current[i].stopVerified===false))return [];
 return calls;
}

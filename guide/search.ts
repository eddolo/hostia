export function enhance(root:HTMLElement){
 const one=<T extends HTMLElement>(s:string)=>root.querySelector<T>(s)!;
 const search=one<HTMLInputElement>('input');
 const sections=Array.from(root.querySelectorAll<HTMLElement>('.chapter'));
 const topics=Array.from(root.querySelectorAll('details'));
 const buttons=one('.categories'),expand=one<HTMLButtonElement>('.expand');
 const labels=['All topics',...sections.map(s=>s.dataset.name!)];
 const normalize=(v:string)=>v.toLowerCase().replace(/[^a-z0-9]+/g,' ').trim();
 let group=0;
 function filter(){
   const words=normalize(search.value).split(' ').filter(Boolean);
   buttons.querySelectorAll('button').forEach((b,i)=>b.setAttribute('aria-pressed',String(group===i)));
   let count=0;
   sections.forEach((s,i)=>{
     let has=false;
     s.querySelectorAll('details').forEach(t=>{
       const key=normalize(t.textContent+' '+t.dataset.tags);
       t.hidden=!!(group&&group!==i+1)||!words.every(w=>key.includes(w));
       if(!t.hidden){has=true;count++;t.open=words.length>0}
     });
     s.hidden=!has;
   });
   one('.count span').textContent=count+' of '+topics.length+' topics';
   one('.emptyResult').hidden=!!count;expand.hidden=!count;
   update();
 }
 function update(){
   expand.textContent=topics.every(t=>t.hidden||t.open)?'Collapse all':'Expand all';
 }
 labels.forEach((label,i)=>{
    const b=document.createElement('button');b.type='button';b.textContent=label;
    b.onclick=()=>{group=i;search.value='';filter()};buttons.append(b);
 });
 search.oninput=()=>{group=0;filter()};
 one('.emptyResult button').onclick=()=>{group=0;search.value='';filter();search.focus()};
 expand.onclick=()=>{const open=expand.textContent==='Expand all';topics.forEach(t=>{if(!t.hidden)t.open=open});update()};
 topics.forEach(t=>t.ontoggle=update);
 one('.tools').hidden=false;one('.finder').hidden=false;
 filter();topics[0].open=true;
}

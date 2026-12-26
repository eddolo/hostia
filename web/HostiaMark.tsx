import React from "react";

export function HostiaMark({cinema=false}:{cinema?:boolean}){
  const ink=cinema?"#091312":"#103a32";
  return <svg width="28" height="28" viewBox={cinema?"5 5 30 30":"0 0 40 40"} aria-hidden="true">
    {!cinema&&<rect width="40" height="40" rx="11" fill={ink}/>}
    <g fill={cinema?"currentColor":"#bdff9b"}>
      <rect x="7" y="7" width="9" height="26" rx="3"/>
      <rect x="24" y="7" width="9" height="26" rx="3"/>
      <path d="M14 17h12v6H14z"/>
    </g>
    <path d="M10 11h3m14 0h3" stroke={ink} strokeWidth="1.6" strokeLinecap="round"/>
    <g fill={ink}><circle cx="11.5" cy="28" r="1.6"/><circle cx="28.5" cy="28" r="1.6"/></g>
  </svg>
}

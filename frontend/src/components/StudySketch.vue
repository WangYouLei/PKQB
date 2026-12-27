<template>
  <svg class="sketch" viewBox="0 0 384 222" aria-hidden="true" fill="none">
    <defs>
      <pattern id="squares" x="0" y="0" width="17" height="17" patternUnits="userSpaceOnUse"><path d="M17 0H0V17" stroke="currentColor" stroke-width=".6" opacity=".38"/></pattern>
      <pattern id="pencil" width="5" height="5" patternTransform="rotate(30)" patternUnits="userSpaceOnUse"><path d="M0 0V5" stroke="currentColor" stroke-width="2"/></pattern>
    </defs>
    <g transform="rotate(-6 192 110)">
      <rect x="38" y="23" width="299" height="180" rx="10" fill="currentColor" opacity=".09" transform="rotate(12 190 110)"/>
      <rect x="40" y="18" width="300" height="182" rx="10" fill="var(--surface)" stroke="currentColor" stroke-opacity=".3"/>
      <rect x="40" y="18" width="300" height="182" rx="10" fill="url(#squares)"/>
      <path d="M76 18V200" stroke="#ce8062" opacity=".5"/>
      <g stroke="currentColor" stroke-width="2">
        <circle cx="165" cy="105" r="58" fill="#72d5ba" fill-opacity=".24"/>
        <circle cx="233" cy="105" r="58" fill="#ecc87e" fill-opacity=".35"/>
        <path d="M199 58a58 58 0 0 1 0 94 58 58 0 0 1 0-94Z" fill="url(#pencil)" stroke="none"/>
        <path d="M199 154q2 20 23 18m-7-6 8 6-8 5m-114-137-7 6m11-4-3 10M289 53l6-12m-1 18 13-5"/>
      </g>
      <g fill="currentColor" font-family="Georgia, serif" font-size="21" font-style="italic">
        <text x="132" y="111">A</text><text x="250" y="111">B</text><text x="232" y="180">A ∩ B</text>
      </g>
    </g>
  </svg>
</template>

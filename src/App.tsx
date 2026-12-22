import React from 'react';

export default function App() {
  return (
    <main style={{ width: '100vw', height: '100vh', margin: 0, padding: 0, overflow: 'hidden', background: '#050814' }}>
      <iframe
        src="/dados-games-app.html"
        title="Dados Games v1.0 — Banco Binário Ao Vivo"
        style={{ width: '100%', height: '100%', border: 'none', display: 'block' }}
        allow="gamepad; autoplay; fullscreen; clipboard-read; clipboard-write"
      />
    </main>
  );
}

/**
 * Application shell and route table.
 *
 * Routes are added as each page lands; until then the app renders the bare
 * title so the scaffold is buildable on its own.
 */
export default function App() {
  return (
    <main className="app-shell">
      <h1>ModelTrial</h1>
      <p>Frontend scaffold — pages are added in the commits that follow.</p>
    </main>
  );
}

import { Navigate, Route, Routes } from 'react-router-dom';

import { Layout } from './components/Layout';

/**
 * Application shell: navigation, theme control and the health pill are in
 * place, with a single placeholder route. Real pages arrive in the commits
 * that follow.
 */
export default function App() {
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route path="/" element={<p className="muted">Pages are added in the commits that follow.</p>} />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Route>
    </Routes>
  );
}

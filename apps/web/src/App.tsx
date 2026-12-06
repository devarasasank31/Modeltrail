import { Navigate, Route, Routes } from 'react-router-dom';

import { Layout } from './components/Layout';
import { ExperimentDetailPage } from './pages/ExperimentDetailPage';
import { ExperimentsPage } from './pages/ExperimentsPage';
import { NewExperimentPage } from './pages/NewExperimentPage';
import { RunDetailPage } from './pages/RunDetailPage';

/**
 * Route table. `/experiments/new` is declared before `/experiments/:id` so the
 * literal path wins; everything else is static-first too. Dashboard and
 * providers are added in the commit that follows.
 */
export default function App() {
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route path="/" element={<Navigate to="/experiments" replace />} />
        <Route path="/experiments" element={<ExperimentsPage />} />
        <Route path="/experiments/new" element={<NewExperimentPage />} />
        <Route path="/experiments/:id" element={<ExperimentDetailPage />} />
        <Route path="/runs/:id" element={<RunDetailPage />} />
        <Route path="*" element={<Navigate to="/experiments" replace />} />
      </Route>
    </Routes>
  );
}

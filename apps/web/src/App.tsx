import { Navigate, Route, Routes } from 'react-router-dom';

import { Layout } from './components/Layout';
import { ExperimentDetailPage } from './pages/ExperimentDetailPage';
import { ExperimentsPage } from './pages/ExperimentsPage';
import { NewExperimentPage } from './pages/NewExperimentPage';

/**
 * Route table. `/experiments/new` is declared before `/experiments/:id` so the
 * literal path wins. Dashboard, run detail and providers are added in the
 * commits that follow.
 */
export default function App() {
  return (
    <Routes>
      <Route element={<Layout />}>
        <Route path="/" element={<Navigate to="/experiments" replace />} />
        <Route path="/experiments" element={<ExperimentsPage />} />
        <Route path="/experiments/new" element={<NewExperimentPage />} />
        <Route path="/experiments/:id" element={<ExperimentDetailPage />} />
        <Route path="*" element={<Navigate to="/experiments" replace />} />
      </Route>
    </Routes>
  );
}

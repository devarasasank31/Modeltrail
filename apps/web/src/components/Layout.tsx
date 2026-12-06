import { useEffect, useState } from 'react';
import { NavLink, Outlet, useLocation } from 'react-router-dom';

import { getHealth } from '../api/endpoints';
import { useTheme } from '../theme';
import { humanize } from './ui';

type HealthState = 'checking' | 'ok' | 'down';

const NAV_ITEMS = [
  { to: '/', label: 'Dashboard', end: true },
  { to: '/experiments', label: 'Experiments', end: false },
  { to: '/experiments/new', label: 'New experiment', end: false },
  { to: '/providers', label: 'Providers', end: false },
];

/**
 * Application shell: navigation, theme control and a live API health pill.
 *
 * The health probe is deliberately lightweight and polled rather than pushed,
 * because `/api/health` is the same endpoint the Docker healthcheck uses — if
 * it stops answering, the UI says so instead of failing silently on every page.
 */
export function Layout() {
  const { theme, toggle } = useTheme();
  const location = useLocation();
  const [health, setHealth] = useState<HealthState>('checking');
  const [healthDetail, setHealthDetail] = useState<string>('Checking API…');

  useEffect(() => {
    let cancelled = false;

    async function probe() {
      try {
        const report = await getHealth();
        if (cancelled) return;
        const ok = /up|ok|healthy/i.test(report.status);
        setHealth(ok ? 'ok' : 'down');
        setHealthDetail(
          ok
            ? `API ${humanize(report.status)}${report.version ? ` · ${report.version}` : ''}`
            : `API reports ${report.status}`,
        );
      } catch {
        if (cancelled) return;
        setHealth('down');
        setHealthDetail('API unreachable');
      }
    }

    probe();
    const timer = window.setInterval(probe, 30_000);
    return () => {
      cancelled = true;
      window.clearInterval(timer);
    };
  }, []);

  return (
    <div className="shell">
      <aside className="sidebar">
        <div className="brand">
          <span className="brand-mark" aria-hidden="true">MT</span>
          <span className="brand-name">ModelTrial</span>
        </div>

        <nav className="nav" aria-label="Primary">
          {NAV_ITEMS.map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              end={item.end}
              className={({ isActive }) => `nav-link${isActive ? ' active' : ''}`}
            >
              {item.label}
            </NavLink>
          ))}
        </nav>

        <div className="sidebar-foot">
          <div
            className={`health health-${health}`}
            title={healthDetail}
            role="status"
          >
            <span className="health-dot" aria-hidden="true" />
            <span className="health-label">{healthDetail}</span>
          </div>

          <button
            type="button"
            className="theme-toggle"
            onClick={toggle}
            aria-label={`Switch to ${theme === 'dark' ? 'light' : 'dark'} theme`}
            title={`Switch to ${theme === 'dark' ? 'light' : 'dark'} theme`}
          >
            <span aria-hidden="true">{theme === 'dark' ? '☀' : '☾'}</span>
            <span>{theme === 'dark' ? 'Light' : 'Dark'}</span>
          </button>
        </div>
      </aside>

      <main className="main" key={location.pathname}>
        <Outlet />
      </main>
    </div>
  );
}

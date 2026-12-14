import { useEffect } from 'react';
import { Link } from 'react-router';
import { useAuth } from '../auth';

export function HomePage() {
  const { user } = useAuth();
  useEffect(() => {
    document.title = 'AlgoTrack · track your coding journey';
  }, []);
  return (
    <div className="page home">
      <section className="hero">
        <h1>
          Track your progress. <span className="accent">See</span> your solutions run.
        </h1>
        <p className="lead">
          AlgoTrack brings your LeetCode and Codeforces stats into one profile — problems solved, contest ratings,
          streaks and topics — and lets you watch any Java solution execute step by step.
        </p>
        <div className="cta">
          {user ? (
            <Link className="button primary" to={`/u/${user.username}`}>
              Go to your profile
            </Link>
          ) : (
            <Link className="button primary" to="/signup">
              Create your profile
            </Link>
          )}
          <Link className="button" to="/visualize">
            Open the visualizer
          </Link>
        </div>
      </section>

      <section className="features">
        <div className="card feature">
          <h3>Profile tracker</h3>
          <p>All your platforms in one place: solved by difficulty, a year of activity, rating history and badges.</p>
        </div>
        <div className="card feature">
          <h3>Solution visualizer</h3>
          <p>Paste a LeetCode answer as it is. Step through it and watch arrays, trees, lists and the call stack change.</p>
        </div>
        <Link className="card feature link-card" to="/questions">
          <h3>Question tracker</h3>
          <p>
            A sheet of problems by pattern, with progress, notes and a revision list. Open any of them in the
            visualizer.
          </p>
        </Link>
        <div className="card feature soon">
          <h3>
            Contest calendar <small>soon</small>
          </h3>
          <p>Upcoming contests on Codeforces, LeetCode, CodeChef and AtCoder in one view.</p>
        </div>
      </section>
    </div>
  );
}

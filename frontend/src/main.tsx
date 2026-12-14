import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { createBrowserRouter, RouterProvider } from 'react-router';
import App from './App';
import { AuthProvider } from './site/auth';
import { Layout } from './site/Layout';
import { LoginPage, NotFoundPage, SignupPage } from './site/pages/AuthPages';
import { HomePage } from './site/pages/HomePage';
import { ProfilePage } from './site/pages/ProfilePage';
import { QuestionsPage } from './site/pages/QuestionsPage';
import './styles.css';

const router = createBrowserRouter([
  {
    element: <Layout />,
    children: [
      { path: '/', element: <HomePage /> },
      { path: '/login', element: <LoginPage /> },
      { path: '/signup', element: <SignupPage /> },
      { path: '/u/:username', element: <ProfilePage /> },
      { path: '/questions', element: <QuestionsPage /> },
      { path: '/visualize', element: <App /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]);

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <AuthProvider>
      <RouterProvider router={router} />
    </AuthProvider>
  </StrictMode>,
);

import React from 'react';
import ReactDOM from 'react-dom/client';
import { createBrowserRouter, RouterProvider } from 'react-router-dom';

import { AppProviders } from './app/providers/AppProviders';
import { adminRoutes } from './app/router/router';
import './shared/styles/global.css';

const router = createBrowserRouter(adminRoutes);

ReactDOM.createRoot(document.getElementById('root') as HTMLElement).render(
  <AppProviders>
    <RouterProvider router={router} future={{ v7_startTransition: true }} />
  </AppProviders>
);

import { createContext, useContext } from 'react';
import type { ReactNode } from 'react';

import type { PlatformConsoleAuthState } from '../../types';

const PlatformConsoleAuthContext = createContext<PlatformConsoleAuthState | null>(null);

export function PlatformConsoleAuthProvider({
  auth,
  children
}: {
  auth: PlatformConsoleAuthState;
  children: ReactNode;
}) {
  return (
    <PlatformConsoleAuthContext.Provider value={auth}>
      {children}
    </PlatformConsoleAuthContext.Provider>
  );
}

export function useAuth() {
  const context = useContext(PlatformConsoleAuthContext);
  if (!context) {
    throw new Error('useAuth must be used within PlatformConsoleAuthProvider');
  }
  return context;
}

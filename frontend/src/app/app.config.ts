/*
 * Application-wide dependencies are registered here.
 * An Angular provider tells the injector how to create a service.
 * App asks that injector for HttpClient when it loads settings.
 * The browser listeners report uncaught application errors.
 * main.ts passes this configuration into the bootstrap function.
 */
import { ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core'; // The type describes the object below.
import { provideHttpClient } from '@angular/common/http'; // Make HTTP requests available to components.
import { provideRouter } from '@angular/router'; // Load account screens only when visited.

/** Provide the same-origin HTTP client once for this application. */
export const appConfig: ApplicationConfig = {
  // export lets main.ts import this typed constant.
  providers: [
    provideBrowserGlobalErrorListeners(),
    provideHttpClient(),
    provideRouter([
      { path: '', pathMatch: 'full', children: [] }, // The existing preview lives in the application shell.
      // update: Match the editor before the generic account screen. Its code loads only on this route.
      {
        path: 'account/cv',
        loadComponent: () => import('./features/cv/editor').then((m) => m.Editor),
      },
      {
        path: 'account/:screen',
        loadComponent: () => import('./features/account/account').then((m) => m.Account),
      },
      { path: '**', redirectTo: '' }, // Unknown routes have no privileged destination.
    ]),
  ],
};

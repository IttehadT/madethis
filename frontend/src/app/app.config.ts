/*
 * Application-wide dependencies are registered here.
 * An Angular provider tells the injector how to create a service.
 * App asks that injector for HttpClient when it loads settings.
 * The browser listeners report uncaught application errors.
 * main.ts passes this configuration into the bootstrap function.
 */
import { ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core'; // The type describes the object below.
import { provideHttpClient } from '@angular/common/http'; // Make HTTP requests available to components.

/** Provide the same-origin HTTP client once for this application. */
export const appConfig: ApplicationConfig = {
  // export lets main.ts import this typed constant.
  providers: [provideBrowserGlobalErrorListeners(), provideHttpClient()], // Each call contributes application providers.
};

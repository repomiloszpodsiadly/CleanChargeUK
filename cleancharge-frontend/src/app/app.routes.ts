import { Routes } from '@angular/router';
import { DashboardComponent } from './features/dashboard/dashboard.component';

export const routes: Routes = [
  { path: '', component: DashboardComponent },
  { path: 'explore', loadComponent: () => import('./features/explore/explore.component').then((module) => module.ExploreComponent) },
  { path: 'reservations', loadComponent: () => import('./features/reservations/reservations.component').then((module) => module.ReservationsComponent) },
  { path: '**', redirectTo: '' },
];

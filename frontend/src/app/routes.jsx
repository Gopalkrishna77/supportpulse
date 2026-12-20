import { Link, useRouteError } from 'react-router'

import { AuditPage } from '../features/audit/AuditPage.jsx'
import { AcceptInvitePage } from '../features/auth/AcceptInvitePage.jsx'
import { RedirectIfSignedIn } from '../features/auth/AuthLayout.jsx'
import { LoginPage } from '../features/auth/LoginPage.jsx'
import { ForgotPasswordPage, ResetPasswordPage } from '../features/auth/PasswordResetPages.jsx'
import { RegisterPage } from '../features/auth/RegisterPage.jsx'
import { AnalyticsPage } from '../features/analytics/AnalyticsPage.jsx'
import { DashboardPage } from '../features/dashboard/DashboardPage.jsx'
import { EmailsPage } from '../features/emails/EmailsPage.jsx'
import { MailboxPage } from '../features/dev/MailboxPage.jsx'
import { RequireAuth } from '../features/shell/AppShell.jsx'
import { TeamPage } from '../features/team/TeamPage.jsx'
import { CompanyPage, ContactPage } from '../features/customers/CustomerPages.jsx'
import { CustomersPage } from '../features/customers/CustomersPage.jsx'
import { CategoriesPage } from '../features/setup/CategoriesPage.jsx'
import { EscalationRulesPage } from '../features/setup/EscalationRulesPage.jsx'
import { ClassificationRulesPage } from '../features/setup/ClassificationRulesPage.jsx'
import { ArticlePage, KnowledgePage, NewArticlePage } from '../features/knowledge/KnowledgePages.jsx'
import { HelpArticlePage, HelpPage } from '../features/portal/HelpPages.jsx'
import { ServiceLevelsPage } from '../features/setup/ServiceLevelsPage.jsx'
import { IncomingEmailPage } from '../features/inbound/IncomingEmailPage.jsx'
import { NotificationsPage } from '../features/notifications/NotificationsPage.jsx'
import { SavedRepliesPage } from '../features/setup/SavedRepliesPage.jsx'
import { SupportTeamsPage } from '../features/setup/SupportTeamsPage.jsx'
import { NewTicketPage } from '../features/tickets/NewTicketPage.jsx'
import { TicketPage } from '../features/tickets/TicketPage.jsx'
import { TicketsPage } from '../features/tickets/TicketsPage.jsx'
import {
  PortalNewTicketPage,
  PortalTicketPage,
  PortalTicketsPage,
  RequirePortal,
} from '../features/portal/PortalPages.jsx'
import { OrganizationPage } from '../features/settings/OrganizationPage.jsx'
import { PageHeader } from '../components/ui.jsx'

const pages = [
  {
    element: <RedirectIfSignedIn />,
    children: [
      { path: '/login', element: <LoginPage /> },
      { path: '/register', element: <RegisterPage /> },
      { path: '/forgot-password', element: <ForgotPasswordPage /> },
    ],
  },
  { path: '/reset-password', element: <ResetPasswordPage /> },
  { path: '/invite', element: <AcceptInvitePage /> },
  { path: '/dev/mailbox', element: <MailboxPage /> },
  {
    path: '/portal',
    element: <RequirePortal />,
    children: [
      { index: true, element: <PortalTicketsPage /> },
      { path: 'new', element: <PortalNewTicketPage /> },
      { path: 'tickets/:id', element: <PortalTicketPage /> },
      { path: 'help', element: <HelpPage /> },
      { path: 'help/:id', element: <HelpArticlePage /> },
    ],
  },
  {
    path: '/',
    element: <RequireAuth />,
    children: [
      { index: true, element: <DashboardPage /> },
      { path: 'tickets', element: <TicketsPage /> },
      { path: 'tickets/new', element: <NewTicketPage /> },
      { path: 'tickets/:id', element: <TicketPage /> },
      { path: 'customers', element: <CustomersPage /> },
      { path: 'customers/companies/new', element: <CompanyPage /> },
      { path: 'customers/companies/:id', element: <CompanyPage /> },
      { path: 'customers/contacts/new', element: <ContactPage /> },
      { path: 'customers/contacts/:id', element: <ContactPage /> },
      { path: 'analytics', element: <AnalyticsPage /> },
      { path: 'knowledge', element: <KnowledgePage /> },
      { path: 'knowledge/new', element: <NewArticlePage /> },
      { path: 'knowledge/:id', element: <ArticlePage /> },
      { path: 'settings/classification', element: <ClassificationRulesPage /> },
      { path: 'settings/teams', element: <SupportTeamsPage /> },
      { path: 'settings/categories', element: <CategoriesPage /> },
      { path: 'settings/service-levels', element: <ServiceLevelsPage /> },
      { path: 'settings/escalation-rules', element: <EscalationRulesPage /> },
      { path: 'notifications', element: <NotificationsPage /> },
      { path: 'settings/saved-replies', element: <SavedRepliesPage /> },
      { path: 'settings/organization', element: <OrganizationPage /> },
      { path: 'settings/team', element: <TeamPage /> },
      { path: 'settings/audit', element: <AuditPage /> },
      { path: 'settings/incoming-email', element: <IncomingEmailPage /> },
      { path: 'settings/emails', element: <EmailsPage /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]

/** Every page sits under one error boundary, so a crash shows a way out rather than a blank screen. */
export const routes = [{ errorElement: <RouteError />, children: pages }]

function RouteError() {
  const error = useRouteError()
  console.error(error)
  return (
    <div className="grid min-h-dvh place-items-center px-5 text-center">
      <div>
        <h1 className="text-2xl font-semibold">Something went wrong</h1>
        <p className="mt-2 text-ink-soft">Reload the page to try again. If it keeps happening, sign out and back in.</p>
        <a href="/" className="mt-6 inline-block font-medium text-brand underline">
          Go to the dashboard
        </a>
      </div>
    </div>
  )
}

function NotFoundPage() {
  return (
    <>
      <PageHeader title="Page not found" description="That page doesn’t exist, or it hasn’t been built yet." />
      <Link to="/" className="font-medium text-brand underline">
        Go to the dashboard
      </Link>
    </>
  )
}

import { createBrowserRouter, RouterProvider } from 'react-router-dom';
import { Layout } from './components/Layout';
import { MissingState, RouteErrorState } from './components/States';
import { CasePage, FundPage } from './pages/CasePage';
import { CaseDirectoryPage } from './pages/CaseDirectoryPage';
import { HomePage } from './pages/HomePage';
import { AboutPage, ContactPage } from './pages/SitePages';
import { IdentityRoutes, SignInPage, SignUpPage, ChallengePage, AccountPage, EnrollmentPreparationPage, SetPasswordPage, ChangePasswordPage, RecoveryCodesPage, ForgotPasswordPage, VerifyEmailPage, ConfirmEmailPage, OptOutPage } from './identity/IdentityPages';
import { GivingPage, StatusPage } from './donations/DonationPages';
import { ReviewQueuePage, GiftPage, ManualEntryPage } from './donations/AdminDonationPages';
import { TeamListPage, TeamNewPage, TeamMemberPage } from './team/TeamAdminPages';
import { CaseListPage, CaseNewPage, CaseOnePage, FeaturedPage, FundTextPage } from './cases/CaseAdminPages';
import { MoneyPage } from './cases/MoneyPage';
import { DashboardPage } from './staff/Dashboard';
import { RatesPage } from './staff/RatesPage';
import { PaymentMethodPage, PaymentMethodsPage } from './staff/PaymentMethodsPage';
import { StaffPage } from './staff/StaffPage';
import { CategoriesPage } from './staff/CategoriesPage';
import { AuditPage } from './staff/AuditPage';
import { MessagesPage } from './staff/MessagesPage';
import { DeleteAccountPage, EmailSettingsPage, MyGiftsPage, MyPicturePage } from './account/AccountPages';

const router = createBrowserRouter([
  { element: <Layout />, errorElement: <RouteErrorState />, children: [
    { path: '/', element: <HomePage /> },
    { path: '/cases', element: <CaseDirectoryPage /> },
    { path: '/completed', element: <CaseDirectoryPage group="completed" /> },
    { path: '/cases/:code', element: <CasePage /> },
    { path: '/fund', element: <FundPage /> },
    { path: '/about', element: <AboutPage /> },
    { path: '/contact', element: <ContactPage /> },
    { path: '/give', element: <GivingPage /> },
    { path: '/track', element: <StatusPage /> },
    { element: <IdentityRoutes />, children: [
      { path: '/sign-in', element: <SignInPage /> },
      { path: '/sign-up', element: <SignUpPage /> },
      { path: '/auth/mfa', element: <ChallengePage /> },
      { path: '/auth/enroll', element: <EnrollmentPreparationPage /> },
      { path: '/account', element: <AccountPage /> },
      { path: '/auth/set-password', element: <SetPasswordPage /> },
      { path: '/auth/forgot-password', element: <ForgotPasswordPage /> },
      { path: '/auth/verify-email', element: <VerifyEmailPage /> },
      { path: '/auth/confirm-email', element: <ConfirmEmailPage /> },
      { path: '/email/opt-out', element: <OptOutPage /> },
      { path: '/account/password', element: <ChangePasswordPage /> },
      { path: '/account/recovery-codes', element: <RecoveryCodesPage /> },
      { path: '/account/gifts', element: <MyGiftsPage /> },
      { path: '/account/picture', element: <MyPicturePage /> },
      { path: '/account/delete', element: <DeleteAccountPage /> },
      { path: '/account/email', element: <EmailSettingsPage /> },
      { path: '/admin', element: <DashboardPage /> },
      { path: '/admin/donations', element: <ReviewQueuePage /> },
      { path: '/admin/donations/new', element: <ManualEntryPage /> },
      { path: '/admin/donations/:donationId', element: <GiftPage /> },
      { path: '/admin/team', element: <TeamListPage /> },
      { path: '/admin/team/new', element: <TeamNewPage /> },
      { path: '/admin/team/:memberId', element: <TeamMemberPage /> },
      { path: '/admin/cases', element: <CaseListPage /> },
      { path: '/admin/cases/new', element: <CaseNewPage /> },
      { path: '/admin/cases/:code', element: <CaseOnePage /> },
      { path: '/admin/cases/:code/money', element: <MoneyPage /> },
      { path: '/admin/featured', element: <FeaturedPage /> },
      { path: '/admin/fund', element: <FundTextPage /> },
      { path: '/admin/exchange-rates', element: <RatesPage /> },
      { path: '/admin/payment-methods', element: <PaymentMethodsPage /> },
      { path: '/admin/payment-methods/:methodId', element: <PaymentMethodPage /> },
      { path: '/admin/staff', element: <StaffPage /> },
      { path: '/admin/categories', element: <CategoriesPage /> },
      { path: '/admin/audit', element: <AuditPage /> },
      { path: '/admin/messages', element: <MessagesPage /> },
    ] },
    { path: '*', element: <MissingState /> },
  ] },
]);

export function App() { return <RouterProvider router={router} />; }

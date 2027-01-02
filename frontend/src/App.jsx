import { useEffect, useState } from "react";
import { FORBIDDEN_MESSAGE, setForbiddenHandler } from "./api/client.js";
import { useAuth } from "./auth/AuthContext.jsx";
import NavBar, { ROLE_SCREENS } from "./components/NavBar.jsx";
import CheckpointReminder from "./components/CheckpointReminder.jsx";
import SessionWarning from "./components/SessionWarning.jsx";
import LoadingSpinner from "./components/LoadingSpinner.jsx";
import DashboardScreen from "./screens/dashboard/DashboardScreen.jsx";
import PatientDirectory from "./screens/patients/PatientDirectory.jsx";
import RetentionScreen from "./screens/patients/RetentionScreen.jsx";
import DoctorDirectory from "./screens/doctors/DoctorDirectory.jsx";
import AppointmentList from "./screens/appointments/AppointmentList.jsx";
import PaymentsScreen from "./screens/payments/PaymentsScreen.jsx";
import AdminDashboard from "./screens/admin/AdminDashboard.jsx";
import UsersScreen from "./screens/admin/UsersScreen.jsx";
import AuditLogScreen from "./screens/admin/AuditLogScreen.jsx";
import ReversalsScreen from "./screens/admin/ReversalsScreen.jsx";
import LoginScreen from "./screens/auth/LoginScreen.jsx";
import ChangePasswordScreen from "./screens/auth/ChangePasswordScreen.jsx";
import SetupAuthenticatorScreen from "./screens/auth/SetupAuthenticatorScreen.jsx";
import VerifyCodeScreen from "./screens/auth/VerifyCodeScreen.jsx";

const Dashboard = () => (useAuth().user.role === "ADMIN" ? <AdminDashboard /> : <DashboardScreen />);

const SCREENS = {
  dashboard: Dashboard,
  appointments: AppointmentList,
  patients: PatientDirectory,
  doctors: DoctorDirectory,
  payments: PaymentsScreen,
  admin: UsersScreen,
  audit: AuditLogScreen,
  reversals: ReversalsScreen,
  retention: RetentionScreen,
};

export default function App() {
  const { loading, user, pending, username, notice, advance, cancelPending } = useAuth();
  const [screen, setScreen] = useState(null);
  const [forbidden, setForbidden] = useState(false);

  // Any 403 replaces the whole screen, which also drops the data it held. Choosing a menu item starts afresh.
  useEffect(() => {
    setForbiddenHandler(() => setForbidden(true));
    return () => setForbiddenHandler(() => {});
  }, []);

  useEffect(() => {
    setForbidden(false);
  }, [user?.username]);

  if (loading) return <LoadingSpinner />;

  if (!user) {
    switch (pending?.nextStep) {
      case "CHANGE_PASSWORD":
        return <ChangePasswordScreen username={username} onDone={advance} />;
      case "ENROLL_MFA":
        return <SetupAuthenticatorScreen onDone={advance} />;
      case "VERIFY_MFA":
        return <VerifyCodeScreen onDone={advance} onCancel={cancelPending} />;
      default:
        return <LoginScreen onLogin={advance} notice={notice} />;
    }
  }

  // A screen the role may not open falls back to its first allowed one.
  const allowed = ROLE_SCREENS[user.role] ?? [];
  const current = allowed.includes(screen) ? screen : allowed[0];
  const ActiveScreen = SCREENS[current] ?? UsersScreen;

  return (
    <div className="app-layout">
      <SessionWarning />
      <NavBar
        current={current}
        onNavigate={(next) => {
          setForbidden(false);
          setScreen(next);
        }}
      />
      <div className="app-main-area">
        <header className="app-top-header">
          <h1 className="app-header-title">Clinica Medika Office - Management System</h1>
          <p className="app-header-subtitle">
            Management system for scheduling, appointing, listing patients and doctors, and creating payments.
          </p>
        </header>
        <main className="app-content">
          {forbidden ? (
            <p className="error-banner" role="alert">
              {FORBIDDEN_MESSAGE}
            </p>
          ) : (
            <>
              {user.role === "ADMIN" && <CheckpointReminder />}
              <ActiveScreen />
            </>
          )}
        </main>
      </div>
    </div>
  );
}

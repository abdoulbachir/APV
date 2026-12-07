import { useEffect, useMemo, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { Link, Navigate, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { APP_CONFIG } from '../config';
import { useI18n } from '../i18n/I18nContext';
import { IdentityError, readIdentitySession, submitIdentityOnce, type IdentityMutation, type IdentityOps, type IdentitySubmission } from '../api/identity-client';
import type { Account, SessionState, MfaEnrollment, MfaRecoveryCodes } from '../api/generated/identity-api';
import { SessionProvider, SessionBoundary, useIdentitySession } from './SessionProvider';
import type { FormLease, SessionSnapshot } from './session-store';
import { identityCopy } from './copy';
import { makeAuthenticatorQr } from './local-qr';
import { RequiredMark, RequiredNote } from '../forms/Required';
import { addressAsTyped, isEmailAddress } from '../forms/text-rules';
import { accountCopy } from '../account/copy';
import { emailCopy } from './email-copy';
import { linkTokenFor, forgetLinkToken, type LinkPath } from './link-token';
import './identity.css';

function useCopy(){return identityCopy(useI18n().locale);}
const destinations:Record<SessionState,string>={anonymous:'/sign-in',authenticated:'/account',mfa_required:'/auth/mfa',mfa_enrollment_required:'/auth/enroll'};
function Panel({title,children,eyebrow,icon,centred}:{title:string;children:ReactNode;eyebrow?:string;icon?:'mail'|'check';centred?:boolean}){
 const t=useCopy();
 return <section className="identity-wrap"><div className={'identity-panel'+(icon||centred?' identity-centred':'')}><p className="identity-eyebrow">{eyebrow??t.eyebrow}</p>{icon&&<Mark kind={icon}/>}<h1>{title}</h1>{children}<Link className="identity-home" to="/">{t.home}</Link></div></section>;
}
export function IdentityRoutes(){
 const t=useCopy();
 if(APP_CONFIG.apiMode==='mock')return <Panel title={t.login}><p>{t.preview}</p></Panel>;
 return <SessionProvider><Outlet/></SessionProvider>;
}
// Where a person goes once signed in. Donors go back to the page they came from (the giving page,
// say), or else the home page. Staff go to their dashboard, unless the page they came from is a
// staff or account page (a saved link to the review list, a session that ran out there): then back
// to it. Only a path of this site is followed, never a sign-in step.
export function homeFor(account:Account){return account.role==='donor'?'/':'/admin';}
const staffPage=(path:string)=>/^\/(admin|account)(\/|\?|#|$)/.test(path);
function landingFor(account:Account,from:unknown):string{
 const back=safeReturn(from);
 if(account.role==='donor')return back??'/';
 return back&&staffPage(back)?back:'/admin';
}
function safeReturn(from:unknown):string|null{
 if(typeof from!=='string'||!from.startsWith('/')||from.startsWith('//'))return null;
 if(/^\/(sign-in|sign-up|auth\/)/.test(from))return null;
 return from;
}
const isStep=(path:string)=>/^\/(sign-in|sign-up|auth\/)/.test(path);
function GateFallback({snapshot}:{snapshot:SessionSnapshot}){
 const t=useCopy();
 const {refresh}=useIdentitySession();
 const location=useLocation();
 const from=(location.state as {from?:unknown}|null)?.from;
 if(snapshot.reading.status==='checking')return <Panel title={t.checking}><p role="status">{t.checking}</p></Panel>;
 // A refusal for too many requests is said as such: it is not a session that could not be checked.
 if(snapshot.reading.status==='unavailable')return <Panel title={t.login}><p role="alert">{snapshot.reading.error.code==='rate_limited'?t.errors.rate_limited:t.tryAgain}</p><button className="identity-primary" type="button" onClick={()=>void refresh()}>{t.retry}</button></Panel>;
 const reading=snapshot.reading;
 if(reading.status==='authenticated')return <Navigate replace to={landingFor(reading.account,from)}/>;
 // Carry the page to return to through every step: password, code, enrollment.
 const carried=isStep(location.pathname)?from:location.pathname+location.search;
 return <Navigate replace to={destinations[reading.status]} state={safeReturn(carried)?{from:carried}:undefined}/>;
}
export function Guard({allowed,children}:{allowed:readonly SessionState[];children:(account:Account|null)=>ReactNode}){
 return <SessionBoundary allowed={allowed} fallback={snapshot=><GateFallback snapshot={snapshot}/>}>
  {session=>children(session.status==='authenticated'?session.account:null)}
 </SessionBoundary>;
}
function Notice(){
 const t=useCopy();const e=emailCopy(useI18n().locale);const {notice}=useIdentitySession();
 if(!notice)return null;
 const message=({accepted:t.accepted,stale:t.stale,lost:t.lost,uncertain:t.uncertain,signedOut:t.signedOut,already:t.already,passwordChanged:t.passwordChanged,passwordSet:t.passwordSet,codesLost:t.codesLost,accountDeleted:t.accountDeleted,passwordUncertain:t.passwordUncertain,credentialUncertain:t.credentialUncertain,registerUncertain:t.registerUncertain,emailConfirmed:e.confirmed+' '+e.confirmedChanged} as Record<string,string>)[notice];
 return message?<p className="identity-notice" role="status">{message}</p>:null;
}
function useOptions(){
 const {client,snapshot}=useIdentitySession();const {locale}=useI18n();
 const [value,setValue]=useState<'loading'|'open'|'closed'|'error'>('loading');
 // Absent means false (email.md 2.4): "Forgot your password?" shows only when email works.
 const [emailAvailable,setEmailAvailable]=useState(false);
 const [attempt,setAttempt]=useState(0);
 useEffect(()=>{
  let alive=true;
  setValue('loading');
  client.read('getAuthOptions',locale).then(x=>{if(alive){setValue(x.registrationOpen===true?'open':'closed');setEmailAvailable(x.emailAvailable===true);}},()=>{if(alive)setValue('error');});
  return ()=>{alive=false;};
 },[client,locale,snapshot.generation,attempt]);
 return {value,emailAvailable,retry:()=>setAttempt(n=>n+1)};
}
const SECRET_CODES=['invalid_credentials','credential_invalid','mfa_code_invalid'];
// secretOnField: this form has the field a wrong password, code or credential is reported on, so
// the message is shown once, there, and not a second time here.
// Any error code resolves to a message; a code the copy does not list yet (a later contract adds some)
// falls back to the generic failure, as the contract says a client should treat an unknown code.
const errorText=(t:ReturnType<typeof useCopy>,code:string):string=>(t.errors as Record<string,string>)[code]??t.errors.internal_error;
function FormError({error,secretOnField=false}:{error:IdentityError|null;secretOnField?:boolean}){
 const t=useCopy();
 if(error&&secretOnField&&SECRET_CODES.includes(error.code))return null;
 return error?<p className="identity-error" role="alert" tabIndex={-1}>{errorText(t,error.code)}</p>:null;
}
// The contract counts a password in Unicode code points after NFC normalization (identity-and-security 3).
const MIN_PASSWORD_LENGTH=15;
const passwordLength=(value:string)=>[...value.normalize('NFC')].length;
function Field({name,label,type='text',autoComplete,hint,inputMode,dir,error,minLength,marked=true,secretText,reveal,problem}:{name:string;label:string;type?:string;autoComplete?:string;hint?:string;inputMode?:'numeric'|'email';dir?:'ltr';error:IdentityError|null;minLength?:number;marked?:boolean;secretText?:string;reveal?:{show:string;hide:string};problem?:string|null}){
 const t=useCopy();const field=error?.fields.find(x=>x.name===name);
 // A password can be shown while typed; the choice is not kept.
 const [shown,setShown]=useState(false);
 // Only the length is kept, never the value. It is read again after a refused submit, which empties the field.
 const input=useRef<HTMLInputElement>(null);const [length,setLength]=useState(0);
 useEffect(()=>{if(minLength&&input.current)setLength(passwordLength(input.current.value));},[error,minLength]);
 const short=minLength!==undefined&&length>0&&length<minLength;
 const secretError=((name==='password'||name==='currentPassword')&&error?.code==='invalid_credentials')||(name==='credential'&&error?.code==='credential_invalid')||(name==='code'&&error?.code==='mfa_code_invalid');
 const message=problem??(field?(t.fields[field.code as keyof typeof t.fields]??t.fields.invalid_value):secretError&&error?secretText??errorText(t,error.code):null);
 const desc=[hint?name+'-hint':null,short?name+'-length':null,message?name+'-error':null].filter(Boolean).join(' ')||undefined;
 return <div className="identity-field"><label htmlFor={name}>{label}{marked&&<RequiredMark/>}</label>{(()=>{const box=<input ref={input} id={name} name={name} type={reveal&&shown?'text':type} autoComplete={autoComplete} inputMode={inputMode} dir={dir} required aria-invalid={message||short?true:undefined} aria-describedby={desc} autoCapitalize="none" spellCheck={false} onInput={minLength?e=>setLength(passwordLength(e.currentTarget.value)):undefined}/>;
  return reveal?<div className="identity-reveal">{box}<button type="button" className="identity-reveal-button" aria-label={shown?reveal.hide:reveal.show} aria-pressed={shown} aria-controls={name} onClick={()=>setShown(v=>!v)}><svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d="M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/>{shown&&<path d="M4 4l16 16"/>}</svg></button></div>:box;})()}{hint&&<small id={name+'-hint'}>{hint}</small>}{short&&<p className="identity-field-length" id={name+'-length'}>{t.passwordTooShort.replace('{count}',String(length)).replace('{min}',String(minLength))}</p>}{message&&<p className="identity-field-error" id={name+'-error'} role={secretError?'alert':undefined}>{message}</p>}</div>;
}
// Each screen owns its token lease. Revalidation remounts the guarded screen;
// form values are never copied into router state or shared account state.
function useFormLease(){
 const {store,snapshot}=useIdentitySession();const {locale}=useI18n();
 const [lease,setLease]=useState<FormLease|null>(null);
 const [error,setError]=useState<IdentityError|null>(null);
 const [attempt,setAttempt]=useState(0);
 useEffect(()=>{
  let alive=true;setLease(null);setError(null);
  store.prepare(locale).then(x=>{if(alive)setLease(x);},e=>{if(alive)setError(e instanceof IdentityError?e:new IdentityError('network_error',0));});
  return ()=>{alive=false;};
 },[store,snapshot.generation,locale,attempt]);
 return {lease:lease&&store.isCurrent(lease.generation)?lease:null,error,retry:()=>setAttempt(n=>n+1)};
}
function Prepared({children}:{children:(lease:FormLease)=>ReactNode}){
 const t=useCopy();const {lease,error,retry}=useFormLease();
 return lease?<>{children(lease)}</>:error?<><FormError error={error}/><button type="button" className="identity-primary" onClick={retry}>{t.retry}</button></>:<p role="status">{t.preparing}</p>;
}
type PostRequest<K extends IdentityMutation>=IdentityOps[K]['request'];
function useSubmission(lease:FormLease){
 const {client,store,refresh,announce,setNotice}=useIdentitySession();const {locale}=useI18n();
 const [busy,setBusy]=useState(false);const [error,setError]=useState<IdentityError|null>(null);
 const inFlight=useRef(false);const alive=useRef(true);
 useEffect(()=>{alive.current=true;return ()=>{alive.current=false;};},[]);
 async function submit<K extends IdentityMutation>(operation:K,body:PostRequest<K>,onSuccess:(value:IdentityOps[K]['response'])=>void|Promise<void>){
  if(inFlight.current||!store.beginSubmission(lease.generation))return;
  inFlight.current=true;setBusy(true);setError(null);
  try{
   const result:IdentitySubmission<K>=await submitIdentityOnce(client,operation,body,locale,lease);
   if(!alive.current||!store.isCurrent(lease.generation)){
    // A late mutation can still have changed server state. Revalidate, but
    // never display its private result or replay its request.
    if(result.kind==='success'||result.kind==='uncertain')void refresh(true);
    return;
   }
   if(result.kind==='success'){await onSuccess(result.value);return;}
   if(result.reconciliation){
    const r=result.reconciliation;
    setNotice(result.kind==='uncertain'?(operation==='confirmMfaEnrollment'||operation==='regenerateRecoveryCodes'?'codesLost':operation==='changePassword'?'passwordUncertain':operation==='setPasswordWithCredential'?'credentialUncertain':operation==='register'?'registerUncertain':'uncertain'):result.error.code==='csrf_invalid'?'stale':result.error.code==='unauthenticated'?'lost':result.error.code==='already_signed_in'?'already':null);
    if(r.kind==='prepared')store.reconcile(lease.generation,r.form.session,r.form);
    else if(r.kind==='session')store.reconcile(lease.generation,r.session);
    else store.reconcile(lease.generation,{status:'unavailable',error:r.error});
    announce();
   }else setError(result.error);
  }finally{store.endSubmission();inFlight.current=false;if(alive.current)setBusy(false);}
 }
 // Fields the screen refuses before sending (an empty field, the address rule of I&S 2.1): shown as the
 // server's 400 would be, on each field, with focus on the first; nothing sent. These forms turn the
 // browser's own checks off (noValidate), so every check is the site's, in the page's language.
 function refuse(fields:{name:string;code:string}[]){if(!inFlight.current)setError(new IdentityError('validation_error',400,fields));}
 return {busy,error,submit,refuse};
}
function textValue(data:FormData,name:string){return String(data.get(name)??'');}
/** The address field's refusal, if any: empty, or outside the rule (I&S 2.1). The address is read as typed (addressAsTyped). */
function addressRefusal(address:string):{name:string;code:string}[]{return !address?[{name:'email',code:'required'}]:isEmailAddress(address)?[]:[{name:'email',code:'invalid_format'}];}
/** The address field of these forms: a text field, so the browser never changes what was typed (F3). */
function AddressField({label,autoComplete,error,marked}:{label:string;autoComplete:'username'|'email';error:IdentityError|null;marked?:boolean}){
 return <Field name="email" label={label} type="text" inputMode="email" dir="ltr" autoComplete={autoComplete} marked={marked} error={error}/>;
}
function clearSecret(form:HTMLFormElement,name:string){
 const field=form.elements.namedItem(name);
 if(field instanceof HTMLInputElement)field.value='';
}
function focusError(form:HTMLFormElement,error:IdentityError|null){
 if(!error)return;
 const name=error.fields[0]?.name??(error.code==='invalid_credentials'?(form.elements.namedItem('currentPassword')?'currentPassword':'password'):error.code==='mfa_code_invalid'?'code':error.code==='credential_invalid'?'credential':undefined);
 const field=name?form.elements.namedItem(name):null;
 if(field instanceof HTMLElement)field.focus();
 else form.querySelector<HTMLElement>('[role="alert"]')?.focus();
}
function useErrorFocus(error:IdentityError|null){
 const ref=useRef<HTMLFormElement>(null);
 useEffect(()=>{if(ref.current)focusError(ref.current,error);},[error]);
 return ref;
}
function LoginForm({lease}:{lease:FormLease}){
 const t=useCopy();const a=accountCopy(useI18n().locale);const {refresh,setNotice}=useIdentitySession();
 const {busy,error,submit,refuse}=useSubmission(lease);const ref=useErrorFocus(error);
 function onSubmit(e:FormEvent<HTMLFormElement>){
  e.preventDefault();const form=e.currentTarget;const data=new FormData(form);
  // Stay signed in has an effect for donors only; the server decides (donor-accounts 4).
  const body={email:addressAsTyped(data.get('email')),password:textValue(data,'password'),...(data.get('staySignedIn')==='on'?{staySignedIn:true}:{})};
  const refused=[...addressRefusal(body.email),...(body.password?[]:[{name:'password',code:'required'}])];
  if(refused.length){refuse(refused);return;}
  clearSecret(form,'password');
  void submit('login',body,async()=>{setNotice(null);await refresh(true);});
 }
 return <form ref={ref} onSubmit={onSubmit} noValidate><fieldset disabled={busy}><RequiredNote/><AddressField label={t.email} autoComplete="username" error={error}/><Field name="password" label={t.password} type="password" autoComplete="current-password" error={error} secretText={emailCopy(useI18n().locale).loginFailed}/><label className="identity-check"><input type="checkbox" name="staySignedIn" aria-describedby="staySignedIn-hint"/><span>{a.stay.label}</span></label><small className="identity-check-hint" id="staySignedIn-hint">{a.stay.hint}</small><FormError error={error} secretOnField/><button className="identity-primary" type="submit">{busy?t.busy:t.submitLogin}</button></fieldset></form>;
}
function LoginScreen(){
 const t=useCopy();const e=emailCopy(useI18n().locale);const options=useOptions();
 // With email, a donor resets by link; the operator's one-time credential stays reachable (email.md 5).
 return <Panel title={t.login}><p>{t.loginIntro}</p><Notice/><Prepared>{lease=><LoginForm lease={lease}/>}</Prepared>{options.emailAvailable?<Link to="/auth/forgot-password">{e.forgot}</Link>:<Link to="/auth/set-password">{t.setPassword}</Link>}{options.value==='open'&&<Link to="/sign-up">{t.create}</Link>}{options.value==='error'&&<p>{t.registrationUnknown} <button type="button" className="identity-link" onClick={options.retry}>{t.retry}</button></p>}</Panel>;
}
export function SignInPage(){return <Guard allowed={['anonymous']}>{()=> <LoginScreen/>}</Guard>;}
/** A round mark above a title: a letter for "check your email", a tick for success. Decorative. */
function Mark({kind}:{kind:'mail'|'check'}){
 return <span className="identity-mark" aria-hidden="true"><svg width="30" height="30" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round">{kind==='mail'?<><rect x="3" y="5" width="18" height="14" rx="2"/><path d="M3 7l9 6 9-6"/></>:<><circle cx="12" cy="12" r="9"/><path d="M8 12.5l2.7 2.7L16 9.5"/></>}</svg></span>;
}
// Sign-up asks for the address only (email.md 4.1, 0.8.1); the name and the password are chosen
// on the page the emailed link opens. No account exists until then.
function RegisterForm({lease,onAccepted}:{lease:FormLease;onAccepted:(email:string)=>void}){
 const t=useCopy();const e=emailCopy(useI18n().locale);const {locale}=useI18n();const {setNotice}=useIdentitySession();
 const {busy,error,submit,refuse}=useSubmission(lease);const ref=useErrorFocus(error);
 function onSubmit(ev:FormEvent<HTMLFormElement>){
  ev.preventDefault();const body={email:addressAsTyped(new FormData(ev.currentTarget).get('email')),locale};
  const refused=addressRefusal(body.email);if(refused.length){refuse(refused);return;}
  // The same answer for every address.
  void submit('register',body,()=>{setNotice(null);onAccepted(body.email);});
 }
 if(error?.code==='registration_closed')return <p role="status">{t.closed}</p>;
 return <form ref={ref} onSubmit={onSubmit} noValidate><fieldset disabled={busy}><AddressField label={t.email} autoComplete="email" marked={false} error={error}/><FormError error={error}/><button className="identity-primary identity-wide" type="submit">{busy?t.busy:<>{e.joinSubmit} <span aria-hidden="true">→</span></>}</button></fieldset></form>;
}
function RegisterScreen(){
 const t=useCopy();const e=emailCopy(useI18n().locale);const options=useOptions();
 // The address typed is kept in memory only, to show it and to send the link again.
 const [sentTo,setSentTo]=useState<string|null>(null);
 if(sentTo!==null)return <Panel title={e.checkTitle} eyebrow={e.slogan} icon="mail">
  <p role="status">{e.checkBody}</p><p className="identity-address">{sentTo}</p><p className="identity-quiet">{e.checkOpen}</p>
  <div className="identity-help"><strong>{e.checkHelpTitle}</strong><span>{e.checkHelp}</span></div>
  <Prepared>{lease=><ResendForm lease={lease} email={sentTo}/>}</Prepared>
  <button type="button" className="identity-link" onClick={()=>setSentTo(null)}><span aria-hidden="true">← </span>{e.differentEmail}</button>
 </Panel>;
 return <Panel title={e.joinTitle} eyebrow={e.slogan} centred><Notice/>{options.value==='loading'?<p role="status">{t.checking}</p>:options.value==='error'?<><p role="alert">{t.registrationUnknown}</p><button type="button" className="identity-primary" onClick={options.retry}>{t.retry}</button></>:options.value==='closed'?<p>{t.closed}</p>:<><p className="identity-quiet">{e.joinIntro}</p><Prepared>{lease=><RegisterForm lease={lease} onAccepted={setSentTo}/>}</Prepared></>}<p className="identity-quiet">{e.haveAccount} <Link to="/sign-in">{t.login}</Link></p><p className="identity-foot">{e.joinFoot}</p></Panel>;
}
/** "Resend email": one request per press, the same answer whatever the address (email.md 4.3). With no address known, it asks for one. */
function ResendForm({lease,email}:{lease:FormLease;email?:string}){
 const t=useCopy();const e=emailCopy(useI18n().locale);
 const {busy,error,submit,refuse}=useSubmission(lease);const ref=useErrorFocus(error);
 const [sent,setSent]=useState(false);
 function onSubmit(ev:FormEvent<HTMLFormElement>){
  ev.preventDefault();const typed=email??addressAsTyped(new FormData(ev.currentTarget).get('email'));
  setSent(false);
  const refused=addressRefusal(typed);if(refused.length){refuse(refused);return;}
  void submit('resendSignUpLink',{email:typed},()=>{setSent(true);});
 }
 return <form ref={ref} onSubmit={onSubmit} noValidate><fieldset disabled={busy}>{email===undefined&&<><p>{e.resendIntro}</p><AddressField label={t.email} autoComplete="email" error={error}/></>}<FormError error={error}/>{sent&&<p className="identity-notice" role="status">{e.resent}</p>}<button className={email===undefined?'identity-primary':'identity-secondary identity-wide'} type="submit">{busy?t.busy:e.resend}</button></fieldset></form>;
}
export function SignUpPage(){return <Guard allowed={['anonymous']}>{()=> <RegisterScreen/>}</Guard>;}
function ChallengeForm({lease}:{lease:FormLease}){
 const t=useCopy();const {refresh,setNotice}=useIdentitySession();const [recovery,setRecovery]=useState(false);
 const {busy,error,submit}=useSubmission(lease);const ref=useErrorFocus(error);
 function onSubmit(e:FormEvent<HTMLFormElement>){
  e.preventDefault();const form=e.currentTarget;const code=textValue(new FormData(form),'code');
  clearSecret(form,'code');
  void submit('verifyMfa',recovery?{method:'recovery_code',code}:{method:'totp',code},async()=>{setNotice(null);await refresh(true);});
 }
 return <form ref={ref} onSubmit={onSubmit}><fieldset disabled={busy}><Field key={String(recovery)} marked={false} name="code" label={recovery?t.recovery:t.totp} autoComplete="one-time-code" inputMode={recovery?undefined:'numeric'} error={error}/><FormError error={error} secretOnField/><button className="identity-primary" type="submit">{busy?t.busy:t.verify}</button><button type="button" className="identity-link" onClick={()=>setRecovery(v=>!v)}>{recovery?t.useTotp:t.useRecovery}</button></fieldset></form>;
}
function LogoutForm({lease}:{lease:FormLease}){
 const t=useCopy();const {refresh,setNotice}=useIdentitySession();
 const {busy,error,submit}=useSubmission(lease);
 return <><FormError error={error}/><button className="identity-primary" type="button" disabled={busy} onClick={()=>void submit('logout',null,async()=>{setNotice('signedOut');await refresh(true);})}>{busy?t.busy:t.logout}</button></>;
}
export function ChallengePage(){
 const t=useCopy();
 return <Guard allowed={['mfa_required']}>{()=> <Panel title={t.mfa}><p>{t.mfaIntro}</p><Notice/><Prepared>{lease=><><ChallengeForm lease={lease}/><LogoutForm lease={lease}/></>}</Prepared></Panel>}</Guard>;
}
// A receipt is local to its route and bound to the verified post-mutation
// identity and generation. Revalidation or navigation hides it immediately.
type CodeReceipt={generation:number;accountId:string;codes:MfaRecoveryCodes};
function useCodeReceipt(){
 const {snapshot,store,client,announce,setNotice}=useIdentitySession();const {locale}=useI18n();
 const [receipt,setReceipt]=useState<CodeReceipt|null>(null);
 const alive=useRef(true);
 useEffect(()=>{alive.current=true;return()=>{alive.current=false;};},[]);
 useEffect(()=>{
  if(receipt && (snapshot.generation>receipt.generation ||
   (snapshot.generation===receipt.generation &&
   (snapshot.reading.status!=='authenticated'||snapshot.reading.account.id!==receipt.accountId))))setReceipt(null);
 },[snapshot,receipt]);
 async function accept(lease:FormLease,codes:MfaRecoveryCodes){
  // Confirmation rotates session and token. Never display codes until /me
  // confirms a full staff session, and do not retain the old form context.
  try{
   const session=await readIdentitySession(client,locale);
   if(!alive.current||!store.isCurrent(lease.generation)){announce();return;}
   if(session.status==='authenticated' && session.account.role!=='donor' && session.account.mfa.enrolled &&
     (lease.session.status!=='authenticated'||lease.session.account.id===session.account.id) &&
     Array.isArray(codes.codes)&&codes.codes.length===10&&codes.codes.every(x=>typeof x==='string'&&/^[A-Z2-7]{4}(-[A-Z2-7]{4}){3}$/.test(x))&&new Set(codes.codes).size===10){
    setReceipt({generation:lease.generation+1,accountId:session.account.id,codes});
    setNotice(null);
   }else setNotice('codesLost');
   store.reconcile(lease.generation,session);
  }catch(error){
   if(alive.current&&store.isCurrent(lease.generation)){
    setNotice('codesLost');store.reconcile(lease.generation,{status:'unavailable',error:error instanceof IdentityError?error:new IdentityError('network_error',0)});
   }
  }finally{announce();}
 }
 const visible=receipt && snapshot.generation===receipt.generation && snapshot.reading.status==='authenticated' && snapshot.reading.account.id===receipt.accountId?receipt.codes:null;
 return {visible,accept,clear:()=>setReceipt(null)};
}
function RecoveryCodeDisplay({receipt,onDone}:{receipt:MfaRecoveryCodes;onDone:()=>void}){
 const t=useCopy();
 return <Panel title={t.recoveryCodes}><p role="status">{t.codesOnce}</p><ol className="identity-codes">{receipt.codes.map((code,i)=><li key={i}><code>{code}</code></li>)}</ol><p>{t.codesOffline}</p><button type="button" className="identity-primary" onClick={onDone}>{t.codesSaved}</button></Panel>;
}
function AuthenticatorQr({uri}:{uri:string}){
 const t=useCopy();
 const qr=useMemo(()=>{try{return makeAuthenticatorQr(uri);}catch{return null;}},[uri]);
 return qr?<svg className="identity-qr" role="img" aria-label={t.qrLabel} viewBox={'0 0 '+qr.size+' '+qr.size} shapeRendering="crispEdges"><rect width={qr.size} height={qr.size} fill="#fff"/><path d={qr.path} fill="#000"/></svg>:<p>{t.qrUnavailable}</p>;
}
function EnrollmentForm({lease,onCodes}:{lease:FormLease;onCodes:(lease:FormLease,codes:MfaRecoveryCodes)=>Promise<void>}){
 const t=useCopy();
 const [enrollment,setEnrollment]=useState<MfaEnrollment|null>(null);
 const {busy,error,submit}=useSubmission(lease);const ref=useErrorFocus(error);
 function begin(){
  setEnrollment(null);
  void submit('beginMfaEnrollment',null,value=>{setEnrollment(value);});
 }
 function confirm(e:FormEvent<HTMLFormElement>){
  e.preventDefault();const form=e.currentTarget;const code=textValue(new FormData(form),'code');clearSecret(form,'code');
  void submit('confirmMfaEnrollment',{code},async value=>{setEnrollment(null);await onCodes(lease,value);});
 }
 return <><p>{t.enrollIntro}</p>{enrollment?<><AuthenticatorQr uri={enrollment.otpauthUri}/><p className="identity-open-app"><a className="identity-secondary" href={enrollment.otpauthUri}>{t.openAuthenticator}</a><small>{t.openAuthenticatorHint}</small></p><p>{t.manualSecret}</p><code className="identity-secret">{enrollment.secret}</code><form ref={ref} onSubmit={confirm}><fieldset disabled={busy}><Field name="code" marked={false} label={t.totp} autoComplete="one-time-code" inputMode="numeric" error={error}/><FormError error={error} secretOnField/><button type="submit" className="identity-primary">{busy?t.busy:t.confirmEnroll}</button><button type="button" className="identity-link" onClick={begin}>{t.restartEnroll}</button></fieldset></form></>:<><FormError error={error}/><button type="button" className="identity-primary" disabled={busy} onClick={begin}>{busy?t.busy:t.startEnroll}</button></>}</>;
}
export function EnrollmentPreparationPage(){
 const t=useCopy();const navigate=useNavigate();const receipt=useCodeReceipt();
 return <Guard allowed={['mfa_enrollment_required','authenticated']}>{account=>account?
  receipt.visible?<RecoveryCodeDisplay receipt={receipt.visible} onDone={()=>{navigate(homeFor(account),{replace:true});receipt.clear();}}/>:
  <Panel title={t.account}><Notice/><Link to="/account">{t.account}</Link>{account.mfa.enrolled&&<Link to="/account/recovery-codes">{t.regenerate}</Link>}</Panel>:
  <Panel title={t.enroll}><Notice/><Prepared>{lease=><><EnrollmentForm lease={lease} onCodes={receipt.accept}/><LogoutForm lease={lease}/></>}</Prepared></Panel>}</Guard>;
}
function PasswordForm({lease,setup,linkToken}:{lease:FormLease;setup:boolean;linkToken?:string}){
 const t=useCopy();const e=emailCopy(useI18n().locale);const {refresh,setNotice}=useIdentitySession();const navigate=useNavigate();
 const {busy,error,submit}=useSubmission(lease);const ref=useErrorFocus(error);
 function onSubmit(ev:FormEvent<HTMLFormElement>){
  ev.preventDefault();const form=ev.currentTarget;const data=new FormData(form);
  const newPassword=textValue(data,'newPassword');
  const currentPassword=textValue(data,'currentPassword');const credential=linkToken??textValue(data,'credential');
  for(const name of ['newPassword','currentPassword','credential'])clearSecret(form,name);
  // An emailed reset link is sent as the credential (email.md 5.2); it is forgotten once used.
  if(setup)void submit('setPasswordWithCredential',{credential,newPassword},async()=>{if(linkToken)forgetLinkToken();setNotice('passwordSet');await refresh(true);navigate('/sign-in',{replace:true});});
  else void submit('changePassword',{currentPassword,newPassword},async()=>{setNotice('passwordChanged');await refresh(true);navigate('/account',{replace:true});});
 }
 return <form ref={ref} onSubmit={onSubmit}><fieldset disabled={busy}><RequiredNote/>{setup?(linkToken?(error?.code==='credential_invalid'?<p className="identity-error" role="alert" tabIndex={-1}>{e.linkDead} <Link to="/auth/forgot-password">{e.forgotAgain}</Link></p>:null):
  <Field name="credential" label={t.credential} type="password" autoComplete="off" hint={t.credentialHint} error={error}/>):
  <Field name="currentPassword" label={t.currentPassword} type="password" autoComplete="current-password" error={error}/>}
  <Field name="newPassword" label={t.newPassword} type="password" autoComplete="new-password" hint={t.passwordHint} minLength={MIN_PASSWORD_LENGTH} error={error}/><FormError error={error} secretOnField/><button className="identity-primary" type="submit">{busy?t.busy:setup?(linkToken?e.resetSubmit:t.setPassword):t.changePassword}</button></fieldset></form>;
}
export function SetPasswordPage(){
 const t=useCopy();const e=emailCopy(useI18n().locale);
 // Opened from an emailed reset link, the page asks only for the new password; otherwise for the
 // operator's one-time credential, as before (email.md 5.2).
 const linkToken=linkTokenFor('/auth/set-password')??undefined;
 return <Guard allowed={['anonymous']}>{()=> linkToken?
  <Panel title={e.resetTitle}><Notice/><p>{e.resetIntro}</p><Prepared>{lease=><PasswordForm lease={lease} setup linkToken={linkToken}/>}</Prepared><Link to="/sign-in">{t.login}</Link></Panel>:
  <Panel title={t.setPassword}><Notice/><p>{t.setPasswordIntro}</p><Prepared>{lease=><PasswordForm lease={lease} setup/>}</Prepared><Link to="/sign-in">{t.login}</Link></Panel>}</Guard>;
}
export function ChangePasswordPage(){
 const t=useCopy();
 return <Guard allowed={['authenticated']}>{()=> <Panel title={t.changePassword}><Notice/><Prepared>{lease=><PasswordForm lease={lease} setup={false}/>}</Prepared><Link to="/account">{t.account}</Link></Panel>}</Guard>;
}
function RegenerateForm({lease,onCodes}:{lease:FormLease;onCodes:(lease:FormLease,codes:MfaRecoveryCodes)=>Promise<void>}){
 const t=useCopy();const {busy,error,submit}=useSubmission(lease);const ref=useErrorFocus(error);
 function onSubmit(e:FormEvent<HTMLFormElement>){
  e.preventDefault();const form=e.currentTarget;const data=new FormData(form);
  const currentPassword=textValue(data,'currentPassword'),code=textValue(data,'code');
  clearSecret(form,'currentPassword');clearSecret(form,'code');
  void submit('regenerateRecoveryCodes',{currentPassword,code},value=>onCodes(lease,value));
 }
 return <form ref={ref} onSubmit={onSubmit}><fieldset disabled={busy}><RequiredNote/><Field name="currentPassword" label={t.currentPassword} type="password" autoComplete="current-password" error={error}/><Field name="code" label={t.totp} autoComplete="one-time-code" inputMode="numeric" error={error}/><FormError error={error} secretOnField/><button className="identity-primary" type="submit">{busy?t.busy:t.regenerate}</button></fieldset></form>;
}
export function RecoveryCodesPage(){
 const t=useCopy();const navigate=useNavigate();const receipt=useCodeReceipt();
 return <Guard allowed={['authenticated']}>{account=>account&&(
  account.role==='donor'||!account.mfa.enrolled?<Panel title={t.account}><p role="alert">{t.errors.forbidden}</p><Link to="/account">{t.account}</Link></Panel>:
  receipt.visible?<RecoveryCodeDisplay receipt={receipt.visible} onDone={()=>{receipt.clear();navigate('/account',{replace:true});}}/>:
  <Panel title={t.regenerate}><Notice/><p>{t.regenerateIntro}</p><Prepared>{lease=><RegenerateForm lease={lease} onCodes={receipt.accept}/>}</Prepared><Link to="/account">{t.account}</Link></Panel>)}</Guard>;
}
export function AccountPage(){
 const t=useCopy();const {locale}=useI18n();const a=accountCopy(locale);const e=emailCopy(locale);
 return <Guard allowed={['authenticated']}>{account=>account&&<Panel title={t.account}><Notice/><p>{t.accountIntro}</p><dl className="identity-account"><dt>{t.name}</dt><dd>{account.displayName}</dd><dt>{t.email}</dt><dd>{account.email}</dd><dt>{t.role}</dt><dd>{t[account.role]}</dd><dt>{t.verification}</dt><dd>{account.emailVerified?t.verified:t.unverified}</dd>{account.mfa.required&&<><dt>{t.recoveryRemaining}</dt><dd>{account.mfa.recoveryCodesRemaining??'—'}</dd></>}</dl>{account.role!=='donor'&&<Link to="/admin">{t.dashboard}</Link>}{account.permissions.includes('donations.confirm')&&<Link to="/admin/donations">{t.reviewGifts}</Link>}{account.permissions.includes('team.manage')&&<Link to="/admin/team">{t.manageTeam}</Link>}{account.permissions.includes('donations.read_own')&&<Link to="/account/gifts">{a.links.gifts}</Link>}{account.permissions.includes('account.picture')&&<Link to="/account/picture">{a.links.picture}</Link>}<Link to="/account/password">{t.changePassword}</Link>{(account.permissions.includes('account.change_email')||account.permissions.includes('donations.read_own'))&&<Link to="/account/email">{e.settings}</Link>}{account.permissions.includes('account.delete_own')&&<Link to="/account/delete">{a.links.delete}</Link>}{account.role!=='donor'&&account.mfa.enrolled&&<Link to="/account/recovery-codes">{t.regenerate}</Link>}<Prepared>{lease=><LogoutForm lease={lease}/>}</Prepared></Panel>}</Guard>;
}

// ---------------------------------------------------------------- email links (contract/email.md)

/** "Forgot your password?": always the same answer, whatever the address (email.md 5.1). */
function ForgotForm({lease}:{lease:FormLease}){
 const t=useCopy();const e=emailCopy(useI18n().locale);
 const {busy,error,submit,refuse}=useSubmission(lease);const ref=useErrorFocus(error);
 const [sent,setSent]=useState(false);
 function onSubmit(ev:FormEvent<HTMLFormElement>){
  ev.preventDefault();const email=addressAsTyped(new FormData(ev.currentTarget).get('email'));
  setSent(false);
  const refused=addressRefusal(email);if(refused.length){refuse(refused);return;}
  void submit('requestPasswordReset',{email},()=>{setSent(true);});
 }
 return <form ref={ref} onSubmit={onSubmit} noValidate><fieldset disabled={busy}><RequiredNote/><AddressField label={t.email} autoComplete="username" error={error}/><FormError error={error}/>{sent&&<p className="identity-notice" role="status">{e.forgotSent}</p>}<button className="identity-primary" type="submit">{busy?t.busy:sent?e.forgotAgain:e.forgotSubmit}</button></fieldset></form>;
}
export function ForgotPasswordPage(){
 const t=useCopy();const e=emailCopy(useI18n().locale);
 return <Guard allowed={['anonymous']}>{()=> <Panel title={e.forgotTitle}><Notice/><p>{e.forgotIntro}</p><Prepared>{lease=><ForgotForm lease={lease}/>}</Prepared><Link to="/auth/set-password">{e.operatorReset}</Link><Link to="/sign-in">{t.login}</Link></Panel>}</Guard>;
}

/** The link page's token, read once at start-up; null when the page was opened without one. */
function useLinkToken(path:LinkPath){return useState(()=>linkTokenFor(path))[0];}

/** Finishing a sign-up: the link's token with the password chosen at sign-up (email.md 4.4). */
// Finishing a sign-up (email.md 4.4, 0.8.1). The page first checks the link without using it up,
// to show the address or say at once that the link no longer works; then the person chooses a
// display name and a password. On success the person is signed in and welcomed on this page.
function VerifyForm({lease,token}:{lease:FormLease;token:string}){
 const t=useCopy();const e=emailCopy(useI18n().locale);const a=accountCopy(useI18n().locale);const {refresh,setNotice}=useIdentitySession();
 const check=useSubmission(lease);const {busy,error,submit}=useSubmission(lease);const ref=useErrorFocus(error);
 const [address,setAddress]=useState<string|null>(null);
 const [mismatch,setMismatch]=useState(false);
 const asked=useRef(false);
 useEffect(()=>{if(asked.current)return;asked.current=true;void check.submit('checkSignUpLink',{token},v=>{setAddress(v.email);});},[]);// eslint-disable-line react-hooks/exhaustive-deps
 function onSubmit(ev:FormEvent<HTMLFormElement>){
  ev.preventDefault();const form=ev.currentTarget;const data=new FormData(form);
  const password=textValue(data,'password');
  // The second copy is only compared here; it is never sent.
  if(password!==textValue(data,'passwordConfirm')){setMismatch(true);clearSecret(form,'passwordConfirm');form.querySelector<HTMLInputElement>('#passwordConfirm')?.focus();return;}
  setMismatch(false);
  const body={token,displayName:textValue(data,'displayName').trim(),password,...(data.get('staySignedIn')==='on'?{staySignedIn:true}:{}),...(data.get('newCaseEmails')==='on'?{newCaseEmails:true}:{})};
  clearSecret(form,'password');clearSecret(form,'passwordConfirm');
  void submit('confirmSignUp',body,async()=>{forgetLinkToken();setNotice('welcome');await refresh(true);});
 }
 const dead=check.error?.code==='credential_invalid'||error?.code==='credential_invalid';
 if(dead)return <><p className="identity-error" role="alert" tabIndex={-1}>{e.linkDead}</p><ResendForm lease={lease}/></>;
 if(check.error)return <><FormError error={check.error}/><button type="button" className="identity-primary" onClick={()=>{asked.current=false;void check.submit('checkSignUpLink',{token},v=>{setAddress(v.email);});}}>{t.retry}</button></>;
 if(address===null)return <p role="status">{e.verifying}</p>;
 return <><p className="identity-badge"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M8 12.5l2.7 2.7L16 9.5"/></svg>{e.verifiedBadge}</p>
  <p className="identity-quiet">{e.verifyIntro}</p>
  <form ref={ref} onSubmit={onSubmit}><fieldset disabled={busy}><RequiredNote/>
   <div className="identity-field"><label htmlFor="verifiedEmail">{t.email}</label><input id="verifiedEmail" type="email" value={address} readOnly aria-describedby="verifiedEmail-hint" className="identity-readonly"/><small id="verifiedEmail-hint" className="identity-sr">{e.verifiedBadge}</small></div>
   <Field name="displayName" label={t.name} autoComplete="name" hint={e.nameHint} error={error}/>
   <Field name="password" label={t.password} type="password" autoComplete="new-password" hint={t.passwordHint} minLength={MIN_PASSWORD_LENGTH} reveal={{show:e.showPassword,hide:e.hidePassword}} error={error}/>
   <Field name="passwordConfirm" label={e.passwordConfirm} type="password" autoComplete="new-password" reveal={{show:e.showPassword,hide:e.hidePassword}} problem={mismatch?e.passwordMismatch:null} error={null}/>
   <label className="identity-check"><input type="checkbox" name="staySignedIn" aria-describedby="staySignedIn-hint"/><span>{a.stay.label}</span></label><small className="identity-check-hint" id="staySignedIn-hint">{a.stay.hint}</small>
   <label className="identity-check"><input type="checkbox" name="newCaseEmails" aria-describedby="newCaseEmails-hint"/><span>{e.newCasesLabel}</span></label><small className="identity-check-hint" id="newCaseEmails-hint">{e.newCasesHint}</small>
   <FormError error={error}/><button className="identity-primary identity-wide" type="submit">{busy?t.busy:e.verifySubmit}</button></fieldset></form></>;
}
function Welcome(){
 const e=emailCopy(useI18n().locale);const {notice,setNotice}=useIdentitySession();
 // The link is spent; a notice left by a lost answer is answered by this screen itself.
 useEffect(()=>{forgetLinkToken();if(notice&&notice!=='welcome')setNotice(null);},[]);// eslint-disable-line react-hooks/exhaustive-deps
 return <Panel title={e.welcomeTitle} eyebrow={e.slogan} icon="check"><p className="identity-quiet">{e.welcomeBody}</p><Link className="identity-primary identity-button-link" to="/cases">{e.welcomeExplore}</Link><Link to="/account">{e.welcomeAccount}</Link></Panel>;
}
export function VerifyEmailPage(){
 const t=useCopy();const e=emailCopy(useI18n().locale);const token=useLinkToken('/auth/verify-email');const {notice}=useIdentitySession();
 // Signed in by this page: the welcome. That includes a lost answer: the page was opened signed out with
 // a link, and a signed-in session afterwards means the sign-up worked (email.md 4.4). Signed in
 // already when the page opened: the account.
 const openedSignedOut=useRef(false);
 return <Guard allowed={['anonymous','authenticated']}>{account=>{if(!account&&token)openedSignedOut.current=true;return account?(notice==='welcome'||openedSignedOut.current?<Welcome/>:<Navigate replace to="/account"/>):
  <Panel title={e.verifyTitle} eyebrow={e.slogan} centred><Notice/>{token?<Prepared>{lease=><VerifyForm lease={lease} token={token}/>}</Prepared>:<><p role="alert">{e.linkMissing}</p><Prepared>{lease=><ResendForm lease={lease}/>}</Prepared></>}<Link to="/sign-in">{t.login}</Link></Panel>;}}</Guard>;
}

/** Confirming a new address, or the current one (email.md 7.2, 7.3). Works in any session state. */
function ConfirmEmailForm({lease,token}:{lease:FormLease;token:string}){
 const t=useCopy();const e=emailCopy(useI18n().locale);const {refresh,setNotice}=useIdentitySession();
 const {busy,error,submit}=useSubmission(lease);
 // Nothing is sent on load: only the button sends the token.
 const confirm=()=>void submit('confirmEmailChange',{token},async()=>{forgetLinkToken();setNotice('emailConfirmed');await refresh(true);});
 return <>{error&&<p className="identity-error" role="alert" tabIndex={-1}>{error.code==='credential_invalid'?e.linkDead:errorText(t,error.code)}</p>}{error?.code!=='credential_invalid'&&<button type="button" className="identity-primary" disabled={busy} onClick={confirm}>{busy?t.busy:e.confirmSubmit}</button>}</>;
}
export function ConfirmEmailPage(){
 const t=useCopy();const e=emailCopy(useI18n().locale);const token=useLinkToken('/auth/confirm-email');const {notice}=useIdentitySession();
 return <Guard allowed={['anonymous','mfa_required','mfa_enrollment_required','authenticated']}>{account=> <Panel title={e.confirmTitle}><Notice/>{notice==='emailConfirmed'?null:token?<><p>{e.confirmIntro}</p><Prepared>{lease=><ConfirmEmailForm lease={lease} token={token}/>}</Prepared></>:<p role="alert">{e.linkMissing}</p>}{account?<Link to="/account">{t.account}</Link>:<Link to="/sign-in">{t.login}</Link>}</Panel>}</Guard>;
}

/** Stopping gift emails to a guest address (email.md 6.3). One button; loading the page changes nothing; never asks to sign in. */
function OptOutForm({lease,token,onDone}:{lease:FormLease;token:string;onDone:()=>void}){
 const t=useCopy();const e=emailCopy(useI18n().locale);
 const {busy,error,submit}=useSubmission(lease);
 return <>{error&&<p className="identity-error" role="alert" tabIndex={-1}>{error.code==='credential_invalid'?e.linkDead:errorText(t,error.code)}</p>}<button type="button" className="identity-primary" disabled={busy} onClick={()=>void submit('optOutOfGiftEmails',{token},()=>{forgetLinkToken();onDone();})}>{busy?t.busy:e.optOutSubmit}</button></>;
}
function OptOutScreen(){
 const e=emailCopy(useI18n().locale);const token=useLinkToken('/email/opt-out');
 const [done,setDone]=useState(false);
 // A guest has no account here: the page never speaks of one (email.md 6.3).
 return <Panel title={e.optOutTitle} eyebrow={e.giftsTitle}>{done?<p className="identity-notice" role="status">{e.optOutDone}</p>:token?<><p>{e.optOutIntro}</p><Prepared>{lease=><OptOutForm lease={lease} token={token} onDone={()=>setDone(true)}/>}</Prepared></>:<p role="alert">{e.linkMissing}</p>}</Panel>;
}
export function OptOutPage(){
 return <Guard allowed={['anonymous','mfa_required','mfa_enrollment_required','authenticated']}>{()=> <OptOutScreen/>}</Guard>;
}

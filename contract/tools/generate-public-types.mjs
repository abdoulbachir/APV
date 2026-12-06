import {readFileSync,writeFileSync} from 'node:fs';
import YAML from 'yaml';

// Two generated files, split by the x-audience of each schema:
//   public-api.ts    public and shared schemas, and the public read operations (unchanged shape)
//   identity-api.ts  account, request and credential schemas, and the identity operations
const PUBLIC_TAGS=new Set(["Site","Cases","Case history","Team"]);
const DONATION_TAGS=new Set(["Giving","Donation review"]);
const TEAM_TAGS=new Set(["Team administration"]);
const ACCOUNT_TAGS=new Set(["My account"]);
const EMAIL_TAGS=new Set(["Email"]);
const CASE_ADMIN_TAGS=new Set(["Case administration"]);
const MONEY_TAGS=new Set(["Money administration"]);
const CURRENCY_TAGS=new Set(["Currencies"]);
const SUPER_ADMIN_TAGS=new Set(["Payment-method administration","Staff administration"]);
const SITE_ADMIN_TAGS=new Set(["Category administration","Audit log","Contact","Contact messages"]);
const PUBLIC_AUDIENCES=new Set(["public","shared"]);

function generate(spec){
 const schemas=spec.components.schemas,known=new Set(Object.keys(schemas)),quote=JSON.stringify;
 const isPublicSchema=name=>PUBLIC_AUDIENCES.has(schemas[name]["x-audience"]);
 const isPublicOperation=op=>(op.tags??[]).every(tag=>PUBLIC_TAGS.has(tag));
 const imported=new Set();
 function type(s,where){
  if(!s||typeof s!=="object")throw Error("Missing schema at "+where);
  const supported=new Set(["x-audience","$ref","type","enum","const","oneOf","properties","required","additionalProperties","items","description","format","pattern","minimum","maximum","minLength","maxLength","minItems","maxItems","default","example","title"]);
  for(const k of Object.keys(s))if(!supported.has(k))throw Error("Unsupported schema keyword "+k+" at "+where);
  if(s.$ref){const m=/^#\/components\/schemas\/(\w+)$/.exec(s.$ref);if(!m||!known.has(m[1]))throw Error("Invalid schema ref at "+where);if(isPublicSchema(m[1]))imported.add(m[1]);return m[1]}
  if(Object.hasOwn(s,"const"))return quote(s.const);
  if(s.enum)return s.enum.map(v=>quote(v)).join(" | ");
  if(s.oneOf)return s.oneOf.map((v,i)=>type(v,where+"."+i)).join(" | ");
  if(Array.isArray(s.type))return s.type.map(t=>type({type:t},where)).join(" | ");
  switch(s.type){
   case "integer":case "number":return "number";
   case "string":case "boolean":case "null":return s.type;
   case "array":return "Array<"+type(s.items,where+".items")+">";
   case "object":{
    if(s.additionalProperties!==false||!s.properties)throw Error("Unsupported open object at "+where);
    const required=new Set(s.required??[]);
    for(const k of required)if(!Object.hasOwn(s.properties,k))throw Error("Unknown required property at "+where+"."+k);
    return "{ "+Object.entries(s.properties).map(([k,v])=>quote(k)+(required.has(k)?"":"?")+": "+type(v,where+"."+k)+";").join(" ")+" }";
   }
   default:throw Error("Unsupported schema type at "+where);
  }
 }
 const result=["// Generated from contract/openapi.yaml (v"+spec.info.version+"). Do not edit.","// Run: cd contract && npm run generate:types","// Runtime constraints (patterns, numeric bounds, etc.) are enforced by contract tests.",""];
 for(const [name,s] of Object.entries(schemas))if(isPublicSchema(name))result.push("export type "+name+" = "+type(s,name)+";");
 result.push("","export interface PublicReadOperations {");const routes=[];
 for(const [route,item] of Object.entries(spec.paths)){
  for(const [method,op] of Object.entries(item)){
   if(!isPublicOperation(op))continue;
   if(method!=="get")throw Error("Unsupported public operation at "+route);
   const id=op.operationId,response=type(op.responses["200"].content["application/json"].schema,id+".response"),grouped={query:[],path:[]};
   for(const param of op.parameters??[]){
    let v=param;if(v.$ref){const m=/^#\/components\/parameters\/(\w+)$/.exec(v.$ref);if(!m||!spec.components.parameters[m[1]])throw Error("Unsupported parameter ref");v=spec.components.parameters[m[1]]}
    if(v.in==="header")continue;if(!Object.hasOwn(grouped,v.in))throw Error("Unsupported parameter location "+v.in);
    grouped[v.in].push(quote(v.name)+(v.required?"":"?")+": "+type(v.schema,id+"."+v.name)+";");
   }
   result.push("  "+id+": { response: "+response+"; query: { "+grouped.query.join(" ")+" }; path: { "+grouped.path.join(" ")+" }; };");routes.push("  "+id+": "+quote(route)+",");
  }
 }
 result.push("}","","export const publicReadPaths = {",...routes,"} as const;","");

 // Identity: private schemas and operations. Shared types are imported from the public file.
 imported.clear();
 const body=[],operations=[],paths=[],donationOps=[],donationPaths=[],teamOps=[],teamPaths=[],accountOps=[],accountPaths=[],emailOps=[],emailPaths=[],caseOps=[],casePaths=[],moneyOps=[],moneyPaths=[],currencyOps=[],currencyPaths=[],superOps=[],superPaths=[],siteOps=[],sitePaths=[];
 const isDonationOperation=op=>(op.tags??[]).every(tag=>DONATION_TAGS.has(tag));
 const isTeamOperation=op=>(op.tags??[]).every(tag=>TEAM_TAGS.has(tag));
 const isAccountOperation=op=>(op.tags??[]).every(tag=>ACCOUNT_TAGS.has(tag));
 const isEmailOperation=op=>(op.tags??[]).every(tag=>EMAIL_TAGS.has(tag));
 const isCaseAdminOperation=op=>(op.tags??[]).every(tag=>CASE_ADMIN_TAGS.has(tag));
 const isMoneyOperation=op=>(op.tags??[]).every(tag=>MONEY_TAGS.has(tag));
 const isCurrencyOperation=op=>(op.tags??[]).every(tag=>CURRENCY_TAGS.has(tag));
 const isSuperAdminOperation=op=>(op.tags??[]).every(tag=>SUPER_ADMIN_TAGS.has(tag));
 const isSiteAdminOperation=op=>(op.tags??[]).every(tag=>SITE_ADMIN_TAGS.has(tag));
 for(const [name,s] of Object.entries(schemas))if(!isPublicSchema(name))body.push("export type "+name+" = "+type(s,name)+";");
 for(const [route,item] of Object.entries(spec.paths)){
  for(const [method,op] of Object.entries(item)){
   if(isPublicOperation(op))continue;
   if(method!=="get"&&method!=="post")throw Error("Unsupported identity method at "+route);
   const donation=isDonationOperation(op),team=isTeamOperation(op),own=isAccountOperation(op),mail=isEmailOperation(op),cases=isCaseAdminOperation(op),money=isMoneyOperation(op),currency=isCurrencyOperation(op),superAdmin=isSuperAdminOperation(op),siteAdmin=isSiteAdminOperation(op);
   const id=op.operationId;
   const grouped={query:[],path:[]};
   for(const param of op.parameters??[]){
    let v=param;if(v.$ref)v=spec.components.parameters[v.$ref.split("/").pop()];
    if(!v)throw Error("Unresolved parameter on "+id);
    if(v.in==="header")continue;// CSRF, idempotency and upload tokens travel in headers, not in the typed shape
    if(!Object.hasOwn(grouped,v.in))throw Error("Unsupported parameter location "+v.in+" on "+id);
    grouped[v.in].push(quote(v.name)+(v.required?"":"?")+": "+type(v.schema,id+"."+v.name)+";");
   }
   const media=op.requestBody?.content?.["application/json"];
   const request=media?type(media.schema,id+".request"):"null";
   const success=Object.entries(op.responses).filter(([status])=>status.startsWith("2"));
   if(success.length!==1)throw Error("Exactly one success response expected: "+id);
   const [status,given]=success[0];
   // A success answer may be a shared response (components.responses), as the 0.12.0 operations use.
   const ok=given.$ref?spec.components.responses[given.$ref.split("/").pop()]:given;
   if(!ok)throw Error("Unresolved success response on "+id);
   const content=ok.content?.["application/json"];
   const response=content?type(content.schema,id+".response"):"null";
   const states=op["x-session-state"];
   if(!Array.isArray(states)||!states.length)throw Error("Missing x-session-state: "+id);
   const entry="  "+id+": { method: "+quote(method.toUpperCase())+"; request: "+request+"; response: "+response+"; status: "+status+"; query: { "+grouped.query.join(" ")+" }; path: { "+grouped.path.join(" ")+" }; allowedStates: "+states.map(quote).join(" | ")+"; };";
   (donation?donationOps:team?teamOps:own?accountOps:mail?emailOps:cases?caseOps:money?moneyOps:currency?currencyOps:superAdmin?superOps:siteAdmin?siteOps:operations).push(entry);
   (donation?donationPaths:team?teamPaths:own?accountPaths:mail?emailPaths:cases?casePaths:money?moneyPaths:currency?currencyPaths:superAdmin?superPaths:siteAdmin?sitePaths:paths).push("  "+id+": "+quote(route)+",");
  }
 }
 const csrf=spec.components.parameters.CsrfHeader.name;
 const identity=["// Generated from contract/openapi.yaml (v"+spec.info.version+"). Do not edit.","// Run: cd contract && npm run generate:types","// Private to the signed-in account. Never use these types in a public page's data.","",
  "import type { "+[...imported].sort().join(", ")+" } from './public-api';","",...body,"",
  "/** Send this header, with the token from getCsrfToken, on methods other than GET, HEAD and OPTIONS. */","export const csrfHeaderName = "+quote(csrf)+" as const;","",
  "/** The state of this browser's session. Each operation lists the states in which it may be called. */","export type SessionState = \"anonymous\" | \"mfa_required\" | \"mfa_enrollment_required\" | \"authenticated\";","",
  "export interface IdentityOperations {",...operations,"}","","export const identityPaths = {",...paths,"} as const;","",
  "/** Donation lifecycle operations (contract/donation-lifecycle.md). Reporting needs no account; review needs donations.confirm. */","export interface DonationOperations {",...donationOps,"}","","export const donationPaths = {",...donationPaths,"} as const;","",
  "/** Managing the team of the About page (contract/team-members.md). Every operation needs team.manage. The public read is listTeamMembers, in public-api. */","export interface TeamOperations {",...teamOps,"}","","export const teamPaths = {",...teamPaths,"} as const;","",
  "/** The signed-in person's own gifts, claims, picture and account deletion (contract/donor-accounts.md). */","export interface AccountOperations {",...accountOps,"}","","export const accountPaths = {",...accountPaths,"} as const;","",
  "/** Email (contract/email.md, version 0.8.0): confirming a sign-up, password reset, changing the address, gift-email settings. */","export interface EmailOperations {",...emailOps,"}","","export const emailPaths = {",...emailPaths,"} as const;","",
  "/** Case administration (contract/case-administration.md, version 0.9.0). Needs cases.manage, case_updates.post, cases.review or fund.manage as each operation says. */","export interface CaseAdminOperations {",...caseOps,"}","","export const caseAdminPaths = {",...casePaths,"} as const;","",
  "/** Money out (contract/money-out.md, version 0.10.0): disbursements, their proof, transfers and corrections. */","export interface MoneyOperations {",...moneyOps,"}","","export const moneyPaths = {",...moneyPaths,"} as const;","",
  "/** Currencies (contract/currencies.md, version 0.11.0): the three currencies and their rates. The read is public; setting a rate needs exchange_rates.manage. */","export interface CurrencyOperations {",...currencyOps,"}","","export const currencyPaths = {",...currencyPaths,"} as const;","",
  "/** Super administration (contract/super-administration.md, version 0.12.0): payment methods and administrators. Needs payment_methods.manage or staff.manage; every change carries the re-check. */","export interface SuperAdminOperations {",...superOps,"}","","export const superAdminPaths = {",...superPaths,"} as const;","",
  "/** Site administration (contract/site-administration.md, version 0.13.0): categories (categories.manage), the audit log (audit.read), contact messages (contact_messages.read), and the public contact form (sendContactMessage, any session state). No re-check. */","export interface SiteAdminOperations {",...siteOps,"}","","export const siteAdminPaths = {",...sitePaths,"} as const;",""];
 return {publicApi:result.join("\n"),identityApi:identity.join("\n")};
}

const source=new URL('../openapi.yaml',import.meta.url);
const targets={
 publicApi:new URL('../../src/api/generated/public-api.ts',import.meta.url),
 identityApi:new URL('../../src/api/generated/identity-api.ts',import.meta.url),
};
const generated=generate(YAML.parse(readFileSync(source,'utf8')));
if(process.argv.includes('--check')){
 for(const [name,target] of Object.entries(targets)){
  let current=null;try{current=readFileSync(target,'utf8')}catch{}
  if(current!==generated[name])throw Error('Generated API types are stale ('+target.pathname.split('/').pop()+'). Run npm run generate:types in contract/.');
 }
 console.log('Generated API types match OpenAPI');
}else{for(const [name,target] of Object.entries(targets))writeFileSync(target,generated[name]);console.log('Generated API types updated');}

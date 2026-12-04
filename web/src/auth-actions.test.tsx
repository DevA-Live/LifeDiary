import {describe,it,expect,vi} from 'vitest';
import {ApiClient} from './api';
import {renderToString} from 'react-dom/server';
import {MemoryRouter} from 'react-router-dom';
import {AuthProvider} from './auth';
import {AuthForm,authForms} from './AuthPages';
const response=(data:unknown,status=200)=>new Response(status===204?null:JSON.stringify(data),{status,headers:{'content-type':'application/json'}});
const csrf=()=>response({token:'synthetic-token',headerName:'X-XSRF-TOKEN'});
describe('auth forms and W1.1 actions',()=>{
 for(const action of ['register','verify','verify-resend','verify-recovery','reset-request','reset'] as const){
  it(action+' uses exact public endpoint and CSRF',async()=>{
   const request=vi.fn().mockResolvedValueOnce(csrf()).mockResolvedValueOnce(['register','verify-resend','reset-request'].includes(action)?new Response(null,{status:202}):response(null,204));const input={token:'synthetic',password:'long-synthetic-password',email:'qa@example.test'};
   await new ApiClient(request).authAction(action,input);
   expect(request.mock.calls[1][0]).toBe('/api/v2/auth/'+action);expect(request.mock.calls[1][1].body).toBe(JSON.stringify(input));expect(request.mock.calls[1][1].headers['X-XSRF-TOKEN']).toBe('synthetic-token');
  });
 }
 it('wrong current password is not replayed or silently refreshed',async()=>{
  const request=vi.fn().mockResolvedValueOnce(response({id:'a'})).mockResolvedValueOnce(csrf()).mockResolvedValueOnce(response({},401));
  await expect(new ApiClient(request).authAction('password',{currentPassword:'wrong',newPassword:'long-new-password'},true)).rejects.toMatchObject({status:401});expect(request).toHaveBeenCalledTimes(3);
 });
 it('revokes selected session with DELETE rather than arbitrary user identity',async()=>{
  const request=vi.fn().mockResolvedValueOnce(response({id:'a'})).mockResolvedValueOnce(csrf()).mockResolvedValueOnce(response(null,204));await new ApiClient(request).endSession('session-id');
  expect(request.mock.calls[2][0]).toBe('/api/v2/auth/sessions/session-id');expect(request.mock.calls[2][1].method).toBe('DELETE');expect(request.mock.calls[2][1].body).toBeUndefined();
 });
 for(const path of Object.keys(authForms).filter(p=>p!=='/account/password'))it('renders '+path+' with accessible form and secret fields',()=>{
  const html=renderToString(<MemoryRouter initialEntries={[path]}><AuthProvider><AuthForm/></AuthProvider></MemoryRouter>);
  expect(html).toContain('<form');expect(html).toContain('htmlFor' in {}?'never':'for="auth-');
  if(authForms[path as keyof typeof authForms].password){expect(html).toContain('minLength="15"');expect(html).toContain('auth-confirm');}
  if(authForms[path as keyof typeof authForms].token){expect(html).toContain('id="auth-token"');expect(html).toContain('type="password"');}
 });
 it('protects password-change UI while anonymous',()=>{
  const html=renderToString(<MemoryRouter initialEntries={['/account/password']}><AuthProvider><AuthForm/></AuthProvider></MemoryRouter>);expect(html).not.toContain('<form');
 });
});


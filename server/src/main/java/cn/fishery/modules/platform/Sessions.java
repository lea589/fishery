package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.io.IOException;
import java.security.Principal;
import java.util.*;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.session.SessionRegistryImpl;
import org.springframework.security.web.session.HttpSessionEventPublisher;

@RestController
@RequestMapping("/api/v1")
public class Sessions {
    final JdbcTemplate db;
    public Sessions(JdbcTemplate db) { this.db=db; }

    @Bean BCryptPasswordEncoder encoder() { return new BCryptPasswordEncoder(); }

    @Bean UserDetailsService users() {
        return login -> db.query("select login,password_hash from account where login=? and enabled=true and password_hash is not null",
            (rs,row) -> User.withUsername(rs.getString(1)).password(rs.getString(2)).roles("USER").build(), login)
            .stream().findFirst().orElseThrow(() -> new UsernameNotFoundException("账号不可用"));
    }

    private static void send(ObjectMapper mapper,HttpServletResponse res,int status,Result body) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
        mapper.writeValue(res.getOutputStream(),body);
    }

    @Bean SessionRegistry registry() { return new SessionRegistryImpl(); }
    @Bean HttpSessionEventPublisher sessionEvents() { return new HttpSessionEventPublisher(); }

    @Bean SecurityFilterChain security(HttpSecurity http,ObjectMapper mapper,SessionRegistry registry,AuditService audit) throws Exception {
        return http.authorizeHttpRequests(a -> a.requestMatchers("/api/v1/csrf","/error").permitAll()
                .anyRequest().authenticated())
            .sessionManagement(s -> s.maximumSessions(-1).sessionRegistry(registry)
                .expiredSessionStrategy(e -> send(mapper,e.getResponse(),401,
                        new Result("LOGIN_REQUIRED","登录状态已失效，请重新登录",null))))
            .requestCache(c -> c.disable())
            .formLogin(l -> l.loginProcessingUrl("/api/v1/sessions")
                .successHandler((req,res,a) -> {
                    long id=db.queryForObject("select id from account where login=?",Long.class,a.getName());
                    db.update("""
                        insert into account_profile(user_id,last_login_at) values(?,current_timestamp(3))
                        on duplicate key update last_login_at=current_timestamp(3)
                        """,id);
                    var result=Result.ok(a.getName());
                    audit.authentication(a.getName(),"LOGIN_OK",req.getRemoteAddr(),result);
                    send(mapper,res,200,result);
                })
                .failureHandler((req,res,e) -> {
                    var result=new Result("LOGIN_FAILED","账号或密码有误",null);
                    audit.authentication(req.getParameter("username"),"LOGIN_FAILED",req.getRemoteAddr(),result);
                    send(mapper,res,401,result);
                }))
            .logout(l -> l.logoutUrl("/api/v1/logout")
                .logoutSuccessHandler((req,res,a) -> {
                    var result=Result.ok(null);
                    if(a!=null)audit.authentication(a.getName(),"LOGOUT",req.getRemoteAddr(),result);
                    send(mapper,res,200,result);
                }))
            .exceptionHandling(e -> e.authenticationEntryPoint((req,res,ex) ->
                send(mapper,res,401,new Result("LOGIN_REQUIRED","请登录",null)))
                .accessDeniedHandler((req,res,ex) -> send(mapper,res,403,new Result("FORBIDDEN","会话已变更，请刷新",null))))
            .build();
    }

    @GetMapping("/csrf")
    Result csrf(CsrfToken token) {
        return Result.ok(Map.of("token",token.getToken()));
    }

    public record Viewer(String id,String name,List<String> roles,List<String> permissions) {}

    public Viewer current(Principal principal) {
        var user=db.query("select id,display_name from account where login=? and enabled=true",
            (rs,i) -> new String[]{rs.getString(1),rs.getString(2)},principal.getName())
            .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED,"账户不可用"));
        var roles=db.queryForList("select r.name from app_role r join account_role ar on ar.role_id=r.id where ar.user_id=?",String.class,user[0]);
        var permissions=db.queryForList("""
            select distinct p.code from permission p join role_permission rp on rp.permission_id=p.id
            join account_role ar on ar.role_id=rp.role_id where ar.user_id=?
            """,String.class,user[0]);
        return new Viewer(user[0],user[1],roles,permissions);
    }

    @GetMapping("/me")
    Result me(Principal principal) {
        var viewer=current(principal);
        var org=db.queryForObject("""
            select o.name from account a join org o on o.id=a.org_id where a.id=?
            """,String.class,viewer.id());
        var ports=db.queryForList("""
            select p.name from account_port ap join port p on p.id=ap.port_id
            where ap.user_id=? order by p.id
            """,String.class,viewer.id());
        return Result.ok(Map.of("id",viewer.id(),"name",viewer.name(),"roles",viewer.roles(),
                "permissions",viewer.permissions(),"login",principal.getName(),"org",org,"ports",ports));
    }
}



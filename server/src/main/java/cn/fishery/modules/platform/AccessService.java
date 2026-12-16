package cn.fishery.modules.platform;

import cn.fishery.shared.Result;
import java.time.LocalDate;
import cn.fishery.modules.platform.AccountRepository.Account;
import java.security.Principal;
import jakarta.servlet.http.HttpSession;
import java.util.*;
import java.nio.charset.StandardCharsets;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class AccessService {
    private final JdbcTemplate db;
    private final Sessions sessions;
    private final AccountRepository accounts;
    private final DirectoryRepository directory;
    private final AuditService audit;
    private final NoticeService notices;

    private final BCryptPasswordEncoder encoder;
    private final SessionRegistry registry;
    private final ApplicationEventPublisher events;

    public AccessService(JdbcTemplate db, NoticeService notices,Sessions sessions, AccountRepository accounts,AuditService audit,DirectoryRepository directory,
                            BCryptPasswordEncoder encoder, SessionRegistry registry, ApplicationEventPublisher events) {
        this.encoder=encoder;
        this.registry=registry;
        this.events=events;
        this.db=db;
        this.sessions=sessions;
        this.accounts=accounts;
        this.directory=directory;
        this.audit=audit;
        this.notices=notices;
    }

    record PortChoice(String id,String code,String name,String orgId) {}
    record Role(String id,String code,String name,int version,int members,List<String> permissions) {}
    record AccountEdit(int version,boolean enabled,Set<String> roles,Set<String> ports,String name,String orgId) {}
    record NewAccount(String login,String password,AccountEdit profile) {}
    record Reset(Integer version,String password) {}
    record Change(String currentPassword,String password) {}
    record SessionsRevoked(String login) {}
    record Permission(String id,String code,String name,String parentId) {}

    private long require(Principal actor,String permission) {
        var viewer=sessions.current(actor);
        if(!viewer.permissions().contains(permission)) throw new ResponseStatusException(FORBIDDEN,"无操作权限");
        return Long.parseLong(viewer.id());
    }

    private Map<String,List<String>> links(String sql) {
        Map<String,List<String>> result=new HashMap<>();
        db.query(sql,r->{ result.computeIfAbsent(r.getString(1),k->new ArrayList<>()).add(r.getString(2)); });
        return result;
    }

    private List<Role> roles() {
        var permissions=links("select role_id,permission_id from role_permission");
        return db.query("select id,code,name,version,(select count(*) from account_role ar where ar.role_id=app_role.id) from app_role order by id",
                (r,i)->new Role(r.getString(1),r.getString(2),r.getString(3),r.getInt(4),r.getInt(5),
                        permissions.getOrDefault(r.getString(1),List.of())));
    }

    @Transactional(readOnly=true)
    public Result catalog(Principal actor) {
        require(actor,"iam:manage");
        return Result.ok(Map.of("roles",roles(),
            "orgs",directory.options(),
            "ports",db.query("select id,code,name,org_id from port order by id",
                    (r,i)->new PortChoice(r.getString(1),r.getString(2),r.getString(3),r.getString(4))),
            "permissions",db.query("select id,code,name,parent_id from permission order by id",
                    (r,i)->new Permission(r.getString(1),r.getString(2),r.getString(3),r.getString(4)))));
    }

    private void checkIds(Set<String> requested,List<String> allowed) {
        if(requested==null || !allowed.containsAll(requested))
            throw new ResponseStatusException(BAD_REQUEST,"包含不可分配的选项");
    }

    private void checkVersion(int affected) {
        if(affected!=1) throw new ResponseStatusException(CONFLICT,"数据已变更，请刷新后再操作");
    }

    private Account editableAccount(long operator,long id) {
        var account=accounts.get(id);
        if(operator==id || roles().stream().anyMatch(r->r.code().equals("ADMIN") && account.roles().contains(r.id())))
            throw new ResponseStatusException(FORBIDDEN,"不能修改自身或内置管理员");
        return account;
    }

    private void validate(AccountEdit edit) {
        if(edit==null || edit.name()==null || edit.name().isBlank() || edit.name().strip().length()>64)
            throw new ResponseStatusException(BAD_REQUEST,"姓名须为 1 至 64 个字符");
        if(edit.enabled() && (edit.roles()==null || edit.roles().isEmpty()))
            throw new ResponseStatusException(BAD_REQUEST,"启用账号至少需要一个角色");
        checkIds(edit.roles(),roles().stream().filter(r->!r.code().equals("ADMIN")).map(Role::id).toList());
        checkIds(edit.ports(),db.queryForList("select id from port",String.class));
        if(!db.queryForList("select id from org",String.class).contains(edit.orgId()))
            throw new ResponseStatusException(BAD_REQUEST,"请选择有效机构");
    }

    private Map<String,Object> snapshot(Account account) {
        return Map.of("login",account.login(),"name",account.name(),"org",account.org(),"enabled",account.enabled(),
                "roles",names("app_role",account.roles()),"ports",names("port",account.ports()));
    }

    private List<String> names(String table,Collection<String> ids) {
        if(ids.isEmpty()) return List.of();
        String params=String.join(",",Collections.nCopies(ids.size(),"?"));
        return db.queryForList("select name from "+table+" where id in ("+params+") order by id",String.class,ids.toArray());
    }

    private String encode(String password) {
        if(password==null || password.isBlank() || password.codePointCount(0,password.length())<12
                || password.getBytes(StandardCharsets.UTF_8).length>72)
            throw new ResponseStatusException(BAD_REQUEST,"密码至少 12 个字符，最多 72 个 UTF-8 字节");
        return encoder.encode(password);
    }

    @Transactional
    public Result create(Principal actor,NewAccount input) {
        long operator=require(actor,"iam:manage");
        var edit=input.profile();
        validate(edit);
        if(input.login()==null || !input.login().matches("[a-zA-Z0-9._-]{3,64}"))
            throw new ResponseStatusException(BAD_REQUEST,"账号须为 3 至 64 位字母、数字、点、下划线或短横线");
        try {
            db.update("insert into account(login,display_name,org_id,enabled,password_hash) values(?,?,?,?,?)",
                    input.login(),edit.name().strip(),edit.orgId(),edit.enabled(),encode(input.password()));
        } catch(DuplicateKeyException ex) {
            throw new ResponseStatusException(CONFLICT,"账号已存在，请更换账号");
        }
        long id=db.queryForObject("select id from account where login=?",Long.class,input.login());
        accounts.assign(id,edit.roles(),edit.ports());
        notices.account(id,"账号已开通",true);
        return audit.write(operator,"IAM_CREATE","account:"+id,Map.of(),snapshot(accounts.get(id)));
    }

    @Transactional
    public Result grant(Principal actor,long id,AccountEdit input) {
        long operator=require(actor,"iam:manage");
        var account=editableAccount(operator,id);
        var edit=new AccountEdit(input.version(),input.enabled(),input.roles(),input.ports(),
                input.name()==null?account.name():input.name(),input.orgId()==null?account.orgId():input.orgId());
        validate(edit);
        if(edit.enabled() && !account.initialized())
            throw new ResponseStatusException(BAD_REQUEST,"请先重置密码，再启用该账号");
        checkVersion(db.update("update account set display_name=?,org_id=?,enabled=?,version=version+1 where id=? and version=?",
                edit.name().strip(),edit.orgId(),edit.enabled(),id,edit.version()));
        accounts.assign(id,edit.roles(),edit.ports());
        if(account.enabled() && !edit.enabled()) events.publishEvent(new SessionsRevoked(account.login()));
        boolean scopeChanged=account.enabled()!=edit.enabled() || !account.orgId().equals(edit.orgId())
                || !edit.roles().equals(new HashSet<>(account.roles())) || !edit.ports().equals(new HashSet<>(account.ports()));
        if(scopeChanged) notices.account(id,"账号状态或授权范围已调整",true);
        else if(!account.name().equals(edit.name().strip())) notices.account(id,"账号姓名已更新",false);
        return audit.write(operator,"IAM_USER","account:"+id,snapshot(account),snapshot(accounts.get(id)));
    }

    @Transactional
    public Result reset(Principal actor,long id,Reset input) {
        long operator=require(actor,"iam:manage");
        var account=editableAccount(operator,id);
        checkVersion(db.update("update account set password_hash=?,version=version+1 where id=? and version=?",
                encode(input.password()),id,input.version()));
        events.publishEvent(new SessionsRevoked(account.login()));
        notices.account(id,"管理员已重置你的密码",false);
        return audit.write(operator,"IAM_RESET","account:"+id,Map.of(),Map.of());
    }

    @Transactional
    public Result change(Principal actor,HttpSession session,Change input) {
        long id=Long.parseLong(sessions.current(actor).id());
        String hash=db.queryForObject("select password_hash from account where id=?",String.class,id);
        if(input.currentPassword()==null || !encoder.matches(input.currentPassword(),hash))
            throw new ResponseStatusException(BAD_REQUEST,"原密码不正确");
        if(input.currentPassword().equals(input.password()))
            throw new ResponseStatusException(BAD_REQUEST,"新密码不能与原密码相同");
        checkVersion(db.update("update account set password_hash=?,version=version+1 where id=? and password_hash=?",
                encode(input.password()),id,hash));
        events.publishEvent(new SessionsRevoked(actor.getName()));
        Result result=audit.write(id,"IAM_PASSWORD","account:"+id,Map.of(),Map.of());
        session.invalidate();
        return result;
    }

    @TransactionalEventListener
    public void expireSessions(SessionsRevoked event) {
        for(Object principal:registry.getAllPrincipals()) {
            if(principal instanceof UserDetails user && user.getUsername().equals(event.login()))
                registry.getAllSessions(principal,false).forEach(session->session.expireNow());
        }
    }

    @Transactional(readOnly=true)
    public Result users(Principal actor,String keyword,Long role,Boolean enabled,int page,int size) {
        require(actor,"iam:manage");
        return Result.ok(accounts.page(keyword,role,enabled,page,size));
    }

    @Transactional(readOnly=true)
    public Result logs(Principal actor,String operator,String action,LocalDate start,LocalDate end,int page,int size,boolean login,Boolean failed,String request) {
        var permissions=sessions.current(actor).permissions();
        if(!permissions.contains(login?"iam:login":"iam:audit")) throw new ResponseStatusException(FORBIDDEN,"无操作权限");
        return Result.ok(audit.logs(operator,action,start,end,page,size,!login && permissions.contains("iam:audit:detail"),login,failed,request));
    }

    record Contact(String phone,String email,int version) {}

    public Result profile(Principal actor) {
        return Result.ok(contact(Long.parseLong(sessions.current(actor).id())));
    }

    private Contact contact(long id) {
        return db.query("select phone,email,version from account_profile where user_id=?",
                (r,i)->new Contact(r.getString(1),r.getString(2),r.getInt(3)),id).stream()
                .findFirst().orElse(new Contact("","",0));
    }

    @Transactional
    public Result updateProfile(Principal actor,Contact input) {
        long id=Long.parseLong(sessions.current(actor).id());
        String phone=Objects.toString(input.phone(),"").strip();
        String email=Objects.toString(input.email(),"").strip();
        if(!phone.isEmpty() && !phone.matches("[+]?[0-9]{7,20}"))
            throw new ResponseStatusException(BAD_REQUEST,"请输入有效的联系电话");
        if(email.length()>254 || (!email.isEmpty() && !email.matches("[^@\\s]+@[^@\\s]+[.][^@\\s]+")))
            throw new ResponseStatusException(BAD_REQUEST,"请输入有效的邮箱地址");
        db.update("insert into account_profile(user_id) values(?) on duplicate key update user_id=user_id",id);
        var before=contact(id);
        checkVersion(db.update("update account_profile set phone=?,email=?,version=version+1 where user_id=? and version=?",
                phone,email,id,input.version()));
        List<String> changed=new ArrayList<>();
        if(!before.phone().equals(phone)) changed.add("联系电话");
        if(!before.email().equals(email)) changed.add("邮箱");
        var result=audit.write(id,"IAM_PROFILE","account:"+id,Map.of(),Map.of("changed",changed));
        return new Result(result.code(),result.message(),contact(id),result.requestId());
    }
}

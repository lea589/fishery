import java.io.Console;
import java.sql.*;
import java.util.Arrays;
import java.nio.charset.StandardCharsets;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Local, one-time setup for the V1 fishery_dev development database. */
class InitAdmin {
    static void insert(Connection db,String sql,Object... values) throws SQLException {
        try(var statement=db.prepareStatement(sql)){
            for(int n=0;n<values.length;n++) statement.setObject(n+1,values[n]);
            if(statement.executeUpdate()!=1) throw new SQLException("Expected exactly one row. Check seed data.");
        }
    }
    static void initialize(Connection db,String hash) throws SQLException {
        db.setAutoCommit(false);
        try{
            insert(db,"insert into app_role(code,name) values('ADMIN','系统管理员')");
            insert(db,"insert into permission(code,name) values('iam:manage','管理账号与角色')");
            insert(db,"insert into permission(code,name) values('iam:audit','查看操作日志')");
            insert(db,"insert into permission(code,name,parent_id) select 'iam:audit:detail','查看变更详情',id from permission where code='iam:audit'");
            for(String code:new String[]{"iam:manage","iam:audit","iam:audit:detail"}){
                insert(db,"insert into role_permission(role_id,permission_id) select r.id,p.id from app_role r cross join permission p where r.code='ADMIN' and p.code=?",code);
            }
            // Grant permissions from any earlier platform migrations.
            try(var statement=db.createStatement()){
                statement.executeUpdate("insert into role_permission(role_id,permission_id) select r.id,p.id from app_role r cross join permission p where r.code='ADMIN' and p.code in ('directory:org','directory:org:write','directory:port','directory:port:write','dict:read','dict:write','iam:login','settings:read','settings:write')");
            }
            insert(db,"insert into account(login,display_name,enabled,org_id,password_hash) select 'admin','系统管理员',true,org_id,? from account where login='staff'",hash);
            insert(db,"insert into account_role(user_id,role_id) select a.id,r.id from account a cross join app_role r where a.login='admin' and r.code='ADMIN'");
            db.commit();
        }catch(SQLException e){db.rollback();throw e;}
    }
    public static void main(String[] args) throws Exception {
        Class.forName("com.mysql.cj.jdbc.Driver");
        var encoder=new BCryptPasswordEncoder();
        if(Arrays.asList(args).contains("--check")){
            String value=java.util.UUID.randomUUID().toString();
            if(!encoder.matches(value,encoder.encode(value)))throw new IllegalStateException();
            System.out.println("Dependencies ready. No database connection made.");
            return;
        }
        Console terminal=System.console();
        if(terminal==null) throw new IllegalStateException("Run in an interactive PowerShell terminal.");
        String url="jdbc:mysql://localhost:3306/fishery_dev?characterEncoding=UTF-8";
        System.out.println("Create application account admin in localhost:3306/fishery_dev. Existing accounts will not be changed.");
        if(!"YES".equals(terminal.readLine("Type YES to continue: ")))return;
        char[] pass=terminal.readPassword("New application password for admin (12+ characters): ");
        char[] repeat=terminal.readPassword("Repeat new application password: ");
        if(!Arrays.equals(pass,repeat)||pass.length<12||new String(pass).isBlank()||new String(pass).getBytes(StandardCharsets.UTF_8).length>72)
            throw new IllegalArgumentException("Passwords must match, 12+ characters, at most 72 UTF-8 bytes.");
        String hash=encoder.encode(new String(pass));
        Arrays.fill(pass,' '); Arrays.fill(repeat,' ');
        String user=System.getenv().getOrDefault("FISH_DB_USER","root");
        char[] password=terminal.readPassword("Local MySQL password for %s: ",user);
        try(var db=DriverManager.getConnection(url,user,new String(password))){
            initialize(db,hash);
            System.out.println("Created admin. Sign in after restarting the updated backend.");
        }finally{Arrays.fill(password,' ');}
    }
}

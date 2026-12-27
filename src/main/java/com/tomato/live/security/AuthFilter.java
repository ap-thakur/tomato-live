package com.tomato.live.security;
import jakarta.servlet.*;import jakarta.servlet.http.*;import org.springframework.stereotype.Component;import org.springframework.web.filter.OncePerRequestFilter;import org.springframework.security.core.context.SecurityContextHolder;import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;import java.io.IOException;import java.util.List;
@Component public class AuthFilter extends OncePerRequestFilter {
 private final JwtService jwt; public AuthFilter(JwtService jwt){this.jwt=jwt;}
 protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)throws ServletException,IOException{
  String h=req.getHeader("Authorization"); if(h!=null&&h.startsWith("Bearer "))try{var c=jwt.parse(h.substring(7));var a=new UsernamePasswordAuthenticationToken(c.getSubject(),null,List.of(()->"ROLE_"+c.get("role",String.class)));SecurityContextHolder.getContext().setAuthentication(a);}catch(Exception ignored){}
  chain.doFilter(req,res);
 }
}

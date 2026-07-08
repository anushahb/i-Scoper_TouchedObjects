// package com.example.method_tracer_plugin;

// import javax.servlet.*;
// import javax.servlet.http.HttpServletRequest;
// import java.io.IOException;

// public class TracePathFilter implements Filter {

//     @Override
//     public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
//             throws IOException, ServletException {
//         if (request instanceof HttpServletRequest) {
//             HttpServletRequest httpRequest = (HttpServletRequest) request;
//             RequestPathHolder.setRequestPath(httpRequest);
//         }
//         try {
//             chain.doFilter(request, response);
//         } finally {
//             RequestPathHolder.clear();
//         }
//     }
// }

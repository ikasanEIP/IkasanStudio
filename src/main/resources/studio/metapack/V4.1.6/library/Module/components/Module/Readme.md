# Module

## Overview

Contains the flows that make up an Ikasan integration application.

## Configuration options

| Property | Meaning |
| --- | --- |
| `protocol` | HTTP scheme advertised by the module (http or https). Normally leave unset; public.service.protocol can advertise HTTPS behind a TLS-terminating proxy. |
| `host` | The host attribute is the hostname or IP address the module advertises to the Dashboard. Defaults to localhost if left unset:  - public.service.address — externally advertised hostname (e.g. behind a proxy)  - server.address — Spring Boot’s bind address  - Defaults to “localhost” if neither is set  So for a deployed module reachable at a real hostname:  public.service.address=my-module.example.com |
| `port` | The port attribute is the HTTP port number the module is listening on — used by the Dashboard to construct the module’s REST URL.  It is resolved in this order:  - public.service.port — the externally advertised port (useful behind a reverse proxy/load balancer)  - server.port — Spring Boot’s own port  - Defaults to 8080 if neither is set  So if your module runs internally on port 8443 but is exposed publicly on port 443 via a proxy, you’d set:  public.service.port=443  and the module will advertise port 443 to the Dashboard. |
| `applicationPackageName` | The java package name for the new module. |

## Detailed configuration

### protocol

This is typically left as default / unset.

The protocol attribute on a Module is the HTTP scheme used to reach the module’s REST endpoint — i.e., “http” or “https”.

Together with host, port, and context, it forms the full base URL of the module so that the Ikasan Dashboard and other services know how to communicate with it.

How it gets set (in ModuleBuilder):

- First checks the Spring property public.service.protocol (useful when behind a reverse proxy/load balancer that terminates TLS).

- Falls back to server.protocol (Spring Boot’s own SSL setting).

- Defaults to “http” if neither is set.

So in practice, if your module is deployed behind HTTPS you’d set:

public.service.protocol=https

and the module will advertise itself as HTTPS to the Dashboard, even if the internal Spring Boot server is still plain HTTP.

## Deployment and operation

Use the application package and HTTP port appropriate to your project. The Blue Console is local to the module; the Ikasan Dashboard aggregates remote modules. Studio generates application files; keep user implementations in user-owned sources. Use the JDK required by the selected pack.

# 5. RS256 tokens that every service checks itself

**Problem.** Seven services need to know who is calling.

**Decision.** user-service signs a token with a private key, and every other service checks it with the public
key. They don't call user-service for each request, so it isn't a bottleneck. The gateway checks tokens too,
but the services don't trust it blindly.

With HS256 there is only one shared secret. Every service that can check a token could then also create one, so
one hacked service could pretend to be any user.

**What we give up.** A token can't be cancelled before it expires, so we keep its life at 15 minutes. Logging
in again is handled by a refresh token, which is stored (as a hash) and can be cancelled. Each refresh token
works once. If an old one shows up again, someone copied it, and we log that user out everywhere.

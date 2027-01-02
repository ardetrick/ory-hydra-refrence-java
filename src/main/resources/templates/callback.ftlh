<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8">
  <title>Callback</title>
  <link rel="stylesheet" href="/pico.min.css">
</head>
<body>
<main class="container"><article>
<h1>Callback</h1>

<#if unknownFlow??>
  <p>This response does not match a flow in progress in this browser, so it was ignored.</p>
  <p><small>Its <code>state</code> value is missing, unknown, or already used. That happens when the
  flow was already finished, was started in another browser or without the start page, or the
  session expired or the app restarted. It is also how a client stops someone else's
  authorization code from being slipped into your session.</small></p>
  <a href="/">Back to start</a>
<#elseif error??>
  <p>Hydra redirected back with an OAuth error instead of a code:</p>
  <pre>${error}<#if errorDescription??>: ${errorDescription}</#if></pre>
  <a href="/">Back to start</a>
<#else>
  <p>Hydra redirected back with an authorization code. Exchange it for tokens to finish the flow.</p>
  <p><small>In a real app your server makes this exchange automatically, without the browser ever
  seeing the code. Here you click it so you can watch the step happen.</small></p>

  <form action="/callback/exchange" method="post">
    <input type="hidden" name="${_csrf.parameterName}" value="${_csrf.token}" />
    <input type="hidden" name="state" value="${state}" />

    <input type="submit" id="exchange" name="submit" value="Exchange code for tokens" />

    <details>
      <summary>View raw code</summary>
      <pre>${code}</pre>
    </details>

    <details>
      <summary>Client credentials</summary>
      <p>Client ID: <code>${clientId}</code></p>
      <p><small>The secret is pre-filled for the seeded demo client; change it if this client has a
      different one.</small></p>
      <label for="clientSecret">Client secret</label>
      <input type="text" id="clientSecret" name="clientSecret" value="omit-for-random-secret-1" />
    </details>
  </form>
</#if>
</article></main>
</body>
</html>

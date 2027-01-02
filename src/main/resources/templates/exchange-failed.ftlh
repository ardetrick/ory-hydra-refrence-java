<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8">
  <title>Token Exchange Failed</title>
  <link rel="stylesheet" href="/pico.min.css">
</head>
<body>
<main class="container"><article>
<h1>Token Exchange Failed</h1>

<#if httpStatus??>
  <p>Hydra's token endpoint did not return tokens. It answered with HTTP ${httpStatus?c}:</p>
  <pre>${body}</pre>
  <p>If the client secret was wrong, go back and correct it. If the code was already used or has
  expired, start a new flow.</p>
<#else>
  <p>Hydra's token endpoint could not be reached or did not answer in time. Check that Hydra is
  running, then go back and try again.</p>
</#if>

<p><a href="/">Back to start</a></p>
</article></main>
</body>
</html>

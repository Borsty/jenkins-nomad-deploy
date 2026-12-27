Behaviour.specify(".nomad-status", "nomad-status", 0, function (element) {
  fetch(element.dataset.url, {
    method: "post",
    headers: crumb.wrap({ "Content-Type": "application/x-www-form-urlencoded" }),
    body: new URLSearchParams({ cluster: element.dataset.cluster }),
  })
    .then((response) => {
      if (!response.ok) {
        throw new Error("Jenkins answered HTTP " + response.status);
      }
      return response.text();
    })
    .then((html) => {
      element.innerHTML = html;
    })
    .catch((error) => {
      element.textContent = "Cannot load the status: " + error.message;
    });
});

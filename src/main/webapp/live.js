Behaviour.specify(".nomad-live-cluster", "nomad-live-cluster", 0, function (element) {
  const refresh = () =>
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
        element.classList.remove("nomad-live-cluster--old");
      })
      .catch(() => element.classList.add("nomad-live-cluster--old"));

  refresh();
  setInterval(() => {
    if (!document.hidden) {
      refresh();
    }
  }, 30000);
});

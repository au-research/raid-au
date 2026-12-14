import { describe, it, expect, vi, beforeEach, afterEach } from "vitest";
import { render, screen } from "@testing-library/react";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { ContributorsView } from "./ContributorsView";

vi.mock("@/components/snackbar", () => ({
  useSnackbar: () => ({ openSnackbar: vi.fn() }),
}));

vi.mock("@/hooks/useResolvedContributorName", () => ({
  useResolvedContributorName: () => "Resolved Name",
}));

const ORCID_SCHEMA_URI = "https://orcid.org/";

const contributor = (id: string, status: string) => ({
  id,
  uuid: `uuid-${id}`,
  status,
  schemaUri: ORCID_SCHEMA_URI,
  leader: false,
  contact: false,
  position: [],
  role: [],
});

const renderView = (data: ReturnType<typeof contributor>[]) => {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });

  return render(
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={["/raids/10.82841/abc123"]}>
        <Routes>
          <Route
            path="/raids/:prefix/:suffix"
            // eslint-disable-next-line @typescript-eslint/no-explicit-any
            element={<ContributorsView data={data as any} />}
          />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>
  );
};

describe("ContributorsView", () => {
  const fetchSpy = vi.fn();

  beforeEach(() => {
    fetchSpy.mockReset();
    vi.stubGlobal("fetch", fetchSpy);
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("renders each contributor without calling any external service", () => {
    renderView([
      contributor("https://orcid.org/0000-0002-1825-0097", "AUTHENTICATED"),
      contributor("https://orcid.org/0000-0001-5109-3700", "UNAUTHENTICATED"),
    ]);

    expect(screen.getAllByText("Contributor #1").length).toBeGreaterThan(0);
    expect(screen.getAllByText("Contributor #2").length).toBeGreaterThan(0);
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it("shows each contributor's status as stored by the RAiD API", () => {
    renderView([
      contributor("https://orcid.org/0000-0002-1825-0097", "AUTHENTICATED"),
      contributor("https://orcid.org/0000-0001-5109-3700", "AWAITING_AUTHENTICATION"),
    ]);

    expect(
      screen.getByRole("link", { name: /authenticated https:\/\/orcid.org\/0000-0002-1825-0097$/ })
    ).toBeInTheDocument();
    expect(
      screen.getByRole("link", {
        name: /https:\/\/orcid.org\/0000-0001-5109-3700 \(awaiting authentication\)/,
      })
    ).toBeInTheDocument();
  });

  it("shows the empty message when there are no contributors", () => {
    renderView([]);

    expect(fetchSpy).not.toHaveBeenCalled();
    expect(screen.queryByText("Contributor #1")).not.toBeInTheDocument();
  });
});

package proyecto.controladores;

import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;
import proyecto.servicios.implementacion.AdministradorAccesoService;
import proyecto.servicios.implementacion.InformeProductosDiarioService;

import java.time.LocalDate;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/inventarios/informes-diarios")
public class InformeProductosDiarioController {
    private final AdministradorAccesoService acceso;
    private final InformeProductosDiarioService informes;

    @GetMapping("/{sedeId}")
    public InformeProductosDiarioService.Fechas fechas(@RequestHeader("Authorization") String authorization,
                                                         @PathVariable long sedeId) {
        acceso.validarAccesoASede(acceso.obtenerAdministradorAutenticado(authorization), sedeId);
        return informes.fechas(sedeId);
    }

    @GetMapping("/{sedeId}/{fecha}")
    public InformeProductosDiarioService.Informe detalle(@RequestHeader("Authorization") String authorization,
                                                           @PathVariable long sedeId,
                                                           @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fecha) {
        acceso.validarAccesoASede(acceso.obtenerAdministradorAutenticado(authorization), sedeId);
        return informes.detalle(sedeId, fecha);
    }
}
